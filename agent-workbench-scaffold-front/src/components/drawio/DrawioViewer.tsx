'use client';

import { forwardRef, useEffect, useImperativeHandle, useRef, useState } from 'react';
import { runtimeEnv } from '@/config/runtime-env';

type GraphViewerApi = {
  processElements: () => void;
};

declare global {
  interface Window {
    GraphViewer?: GraphViewerApi;
  }
}

export type DrawioViewerHandle = {
  /**
   * 导出 SVG。传入 scale 时直接输出目标像素尺寸（viewBox 不变），
   * 这样 PNG 由浏览器按最终分辨率栅格化，而不是先小图再放大。
   */
  getSvg: (scale?: number) => string | null;
  /** 导出内容的自然尺寸（不含预览面板的空白），用于展示 PNG 输出分辨率 */
  getSize: () => { width: number; height: number } | null;
};

type DrawioViewerProps = {
  xml: string;
  className?: string;
  onEdit?: () => void;
};

const VIEWER_SCRIPT_ID = 'drawio-viewer-static-script';
// 只读预览脚本地址：优先取运行时 window.__ENV，其次构建期变量，最后使用官方 CDN。
// 内网/无外网环境可在部署时把 NEXT_PUBLIC_DRAWIO_VIEWER_URL 指向自托管地址。
const VIEWER_SCRIPT_URL = runtimeEnv.drawioViewerUrl;

function normalizeXml(xml: string) {
  const trimmed = xml
    .trim()
    .replace(/^```(?:xml)?\s*/i, '')
    .replace(/\s*```$/, '')
    .trim();

  if (trimmed.startsWith('<mxGraphModel')) {
    return `<mxfile><diagram id="agent-preview" name="Page-1">${trimmed}</diagram></mxfile>`;
  }

  return trimmed;
}

function isValidDrawioXml(xml: string) {
  if (!xml || (!xml.includes('<mxfile') && !xml.includes('<mxGraphModel'))) return false;
  try {
    const doc = new DOMParser().parseFromString(xml, 'text/xml');
    return !doc.querySelector('parsererror');
  } catch {
    return false;
  }
}

/**
 * 清掉引用缺失的 cell（典型：流式增量/历史快照里连线指向尚未生成的节点，
 * 会让 viewer 抛 `mxCellCodec.beforeDecode: source x not found`）
 */
function sanitizeDrawioXml(xml: string) {
  try {
    const doc = new DOMParser().parseFromString(xml, 'text/xml');
    if (doc.querySelector('parsererror')) return xml;

    let changed = false;
    for (let round = 0; round < 5; round += 1) {
      const cells = Array.from(doc.querySelectorAll('mxCell'));
      const ids = new Set<string>();
      cells.forEach((cell) => {
        const id = cell.getAttribute('id');
        if (id) ids.add(id);
      });
      const isMissing = (value: string | null) => !!value && value !== '0' && value !== '1' && !ids.has(value);

      let removed = 0;
      cells.forEach((cell) => {
        if (
          isMissing(cell.getAttribute('parent'))
          || isMissing(cell.getAttribute('source'))
          || isMissing(cell.getAttribute('target'))
        ) {
          cell.parentNode?.removeChild(cell);
          removed += 1;
        }
      });
      if (removed === 0) break;
      changed = true;
    }

    return changed ? new XMLSerializer().serializeToString(doc) : xml;
  } catch {
    return xml;
  }
}

function loadViewerScript() {
  if (typeof window === 'undefined') return Promise.resolve();
  if (window.GraphViewer) return Promise.resolve();

  return new Promise<void>((resolve, reject) => {
    const existing = document.getElementById(VIEWER_SCRIPT_ID) as HTMLScriptElement | null;
    if (existing) {
      existing.addEventListener('load', () => resolve(), { once: true });
      existing.addEventListener('error', () => reject(new Error('viewer script load failed')), { once: true });
      return;
    }

    const script = document.createElement('script');
    script.id = VIEWER_SCRIPT_ID;
    script.src = VIEWER_SCRIPT_URL;
    script.async = true;
    script.onload = () => resolve();
    script.onerror = () => reject(new Error('viewer script load failed'));
    document.head.appendChild(script);
  });
}

const EXPORT_PADDING = 16;

type ContentBox = { x: number; y: number; width: number; height: number };

/**
 * viewer 把整张图缩放到面板里，四周会有大量空白；导出时裁到图形本身，
 * 这样 PNG 的像素尺寸由图表决定，而不是由预览面板大小决定。
 *
 * <p>坐标统一换算到 SVG 用户坐标系（通过 getScreenCTM 的逆矩阵），因此
 * 预览面板无论怎么缩放（CSS zoom / transform），测出来的尺寸和导出结果都不变。</p>
 */
function measureContent(svg: SVGSVGElement): ContentBox {
  const svgRect = svg.getBoundingClientRect();
  const ctm = svg.getScreenCTM();
  // 没有 CTM（未渲染）时退回屏幕坐标
  const toUser = (x: number, y: number) => {
    if (!ctm) return { x, y };
    const point = new DOMPoint(x, y).matrixTransform(ctm.inverse());
    return { x: point.x, y: point.y };
  };

  let minX = Number.POSITIVE_INFINITY;
  let minY = Number.POSITIVE_INFINITY;
  let maxX = Number.NEGATIVE_INFINITY;
  let maxY = Number.NEGATIVE_INFINITY;

  const includeRect = (rect: DOMRect) => {
    if (!rect.width || !rect.height) return;
    // 某些 viewer 版本会插入铺满画布的背景层，排除掉
    if (rect.width > svgRect.width * 4 || rect.height > svgRect.height * 4) return;
    const topLeft = toUser(rect.left, rect.top);
    const bottomRight = toUser(rect.right, rect.bottom);
    minX = Math.min(minX, topLeft.x);
    minY = Math.min(minY, topLeft.y);
    maxX = Math.max(maxX, bottomRight.x);
    maxY = Math.max(maxY, bottomRight.y);
  };

  svg.querySelectorAll('ellipse, rect, path, line, polygon, polyline, text, circle').forEach((element) => {
    // 标签由 foreignObject 承载，单独转换，不参与这里的 bbox
    if (element.closest('foreignObject')) return;
    includeRect(element.getBoundingClientRect());
  });

  // foreignObject 里的文字经常比节点本身更宽；不把它们算进来，导出时
  // 右侧/顶部标签就会被 viewBox 裁掉。
  svg.querySelectorAll('foreignObject').forEach((object) => {
    findTextLeaves(object).forEach((leaf) => {
      includeRect(leaf.getBoundingClientRect());
    });
  });

  if (!Number.isFinite(minX) || !Number.isFinite(minY) || !Number.isFinite(maxX) || !Number.isFinite(maxY)) {
    const topLeft = toUser(svgRect.left, svgRect.top);
    const bottomRight = toUser(svgRect.right, svgRect.bottom);
    return {
      x: topLeft.x,
      y: topLeft.y,
      width: Math.max(1, bottomRight.x - topLeft.x),
      height: Math.max(1, bottomRight.y - topLeft.y),
    };
  }

  return {
    x: minX,
    y: minY,
    width: Math.max(1, maxX - minX),
    height: Math.max(1, maxY - minY),
  };
}

function findTextLeaves(root: Element): HTMLElement[] {
  return Array.from(root.querySelectorAll('*')).filter((element) => {
    const text = (element.textContent || '').trim();
    if (!text) return false;
    return !Array.from(element.children).some((child) => (child.textContent || '').trim());
  }) as HTMLElement[];
}

/**
 * 把 diagrams.net 的 foreignObject 标签转成原生 SVG <text>。
 *
 * <p>浏览器在 canvas 上绘制包含 foreignObject 的 SVG 时会把 canvas 标记为
 * tainted，随后 `toBlob` 直接抛 “Tainted canvases may not be exported”。
 * 因此 PNG 导出前必须先把标签转成原生文本。</p>
 *
 * <p>文本不放到根节点，而是放回 foreignObject 原来的父 <g> 里，并用父节点
 * 的 getScreenCTM 反算出本地坐标。这样文字会跟着图表的 translate/scale
 * 一起缩放，位置和字号与屏幕上看到的一致。</p>
 */
function replaceForeignObjects(svg: SVGSVGElement, clone: SVGSVGElement) {
  const liveObjects = Array.from(svg.querySelectorAll('foreignObject'));
  const clonedObjects = Array.from(clone.querySelectorAll('foreignObject'));

  liveObjects.forEach((liveObject, index) => {
    const clonedObject = clonedObjects[index];
    if (!clonedObject) return;
    const parent = clonedObject.parentNode;
    if (!parent) {
      clonedObject.remove();
      return;
    }

    const parentLive = liveObject.parentNode as SVGGraphicsElement | null;
    const screenMatrix = parentLive?.getScreenCTM?.() || null;
    const inverse = screenMatrix ? screenMatrix.inverse() : null;

    const leaves = findTextLeaves(liveObject);
    if (leaves.length === 0) {
      clonedObject.remove();
      return;
    }

    const replacements: SVGTextElement[] = [];
    leaves.forEach((leaf) => {
      const text = (leaf.innerText || leaf.textContent || '').replace(/\u00a0/g, ' ').trim();
      if (!text) return;
      const rect = leaf.getBoundingClientRect();
      if (!rect.width || !rect.height) return;

      let x = rect.left + rect.width / 2;
      let y = rect.top + rect.height / 2;
      if (inverse) {
        const point = new DOMPoint(x, y).matrixTransform(inverse);
        x = point.x;
        y = point.y;
      }

      const style = window.getComputedStyle(leaf);
      const fontSize = Number.parseFloat(style.fontSize) || 12;
      const fill = style.color || '#000000';
      const fontFamily = style.fontFamily || 'Helvetica';

      const textElement = document.createElementNS('http://www.w3.org/2000/svg', 'text');
      textElement.setAttribute('x', String(x));
      textElement.setAttribute('y', String(y));
      textElement.setAttribute('text-anchor', 'middle');
      textElement.setAttribute('dominant-baseline', 'middle');
      textElement.setAttribute('font-family', fontFamily);
      textElement.setAttribute('font-size', String(fontSize));
      textElement.setAttribute('font-weight', style.fontWeight || 'normal');
      textElement.setAttribute('fill', fill);
      textElement.setAttribute(
        'style',
        `fill:${fill};font-family:${fontFamily};font-size:${fontSize}px;`
          + `font-weight:${style.fontWeight || 'normal'};`,
      );
      textElement.textContent = text;
      replacements.push(textElement);
    });

    if (replacements.length === 0) {
      clonedObject.remove();
      return;
    }
    replacements.forEach((element) => parent.insertBefore(element, clonedObject));
    clonedObject.remove();
  });
}

const DrawioViewer = forwardRef<DrawioViewerHandle, DrawioViewerProps>(
  function DrawioViewer({ xml, className = '', onEdit }, ref) {
    const containerRef = useRef<HTMLDivElement | null>(null);
    const [scriptReady, setScriptReady] = useState(false);
    const [scriptError, setScriptError] = useState(false);

    useImperativeHandle(ref, () => ({
      getSize: () => {
        const svg = containerRef.current?.querySelector('svg');
        if (!svg) return null;
        const content = measureContent(svg);
        return {
          width: Math.max(1, Math.round(content.width + EXPORT_PADDING * 2)),
          height: Math.max(1, Math.round(content.height + EXPORT_PADDING * 2)),
        };
      },
      getSvg: (scale = 1) => {
        const svg = containerRef.current?.querySelector('svg');
        if (!svg) return null;

        const content = measureContent(svg);
        const width = Math.max(1, Math.round(content.width + EXPORT_PADDING * 2));
        const height = Math.max(1, Math.round(content.height + EXPORT_PADDING * 2));
        const outputWidth = Math.max(1, Math.round(width * scale));
        const outputHeight = Math.max(1, Math.round(height * scale));
        const clone = svg.cloneNode(true) as SVGSVGElement;

        // foreignObject -> 原生 text，避免 canvas 被 taint
        replaceForeignObjects(svg, clone);

        clone.setAttribute('xmlns', 'http://www.w3.org/2000/svg');
        clone.setAttribute('width', String(outputWidth));
        clone.setAttribute('height', String(outputHeight));
        clone.setAttribute(
          'viewBox',
          `${content.x - EXPORT_PADDING} ${content.y - EXPORT_PADDING} ${width} ${height}`,
        );
        clone.style.width = `${outputWidth}px`;
        clone.style.height = `${outputHeight}px`;
        clone.style.minWidth = '0';
        clone.style.minHeight = '0';

        const colorScheme = document.createElementNS('http://www.w3.org/2000/svg', 'style');
        colorScheme.textContent = ':root{color-scheme:light}';
        clone.insertBefore(colorScheme, clone.firstChild);
        return `<?xml version="1.0" encoding="UTF-8"?>\n${new XMLSerializer().serializeToString(clone)}`;
      },
    }), []);

    useEffect(() => {
      let cancelled = false;
      loadViewerScript()
        .then(() => {
          if (!cancelled) setScriptReady(true);
        })
        .catch(() => {
          if (!cancelled) setScriptError(true);
        });
      return () => {
        cancelled = true;
      };
    }, []);

    useEffect(() => {
      if (!scriptReady) return;

      const container = containerRef.current;
      if (!container) return;

      const normalized = sanitizeDrawioXml(normalizeXml(xml));
      if (!normalized || !isValidDrawioXml(normalized)) {
        container.innerHTML = '';
        return;
      }

      container.innerHTML = '';
      const graph = document.createElement('div');
      graph.className = 'mxgraph';
      graph.style.width = '100%';
      graph.style.height = '100%';
      graph.style.maxWidth = '100%';
      graph.setAttribute(
        'data-mxgraph',
        JSON.stringify({
          xml: normalized,
          nav: true,
          resize: false,
          toolbar: 'zoom layers',
          lightbox: false,
        }),
      );
      container.appendChild(graph);

      try {
        window.GraphViewer?.processElements();
      } catch (error) {
        console.warn('Failed to render Draw.io preview:', error);
      }

      // viewer-static 在 chromeless 模式下会注入一个屏幕阅读器用的
      // “Text Outline” 入口；它不是图表内容，展开后只会重复所有标签。
      // viewer 会在尺寸变化、字体加载后再次注入，所以 observer 要活到组件卸载，
      // 不能只在挂载后清理几秒就断开。
      const removeTextOutlineEntry = () => {
        container.querySelectorAll('button').forEach((button) => {
          if ((button.textContent || '').trim() === 'Text Outline') {
            (button.parentElement || button).remove();
          }
        });
        container.querySelectorAll('[aria-label="Text Outline"]').forEach((element) => {
          element.remove();
        });
      };
      const observer = new MutationObserver(removeTextOutlineEntry);
      observer.observe(container, { childList: true, subtree: true });
      removeTextOutlineEntry();
      return () => {
        observer.disconnect();
      };
    }, [scriptReady, xml]);

    const normalized = sanitizeDrawioXml(normalizeXml(xml));
    const status: 'loading' | 'ready' | 'empty' | 'invalid' | 'error' = scriptError
      ? 'error'
      : !scriptReady
        ? 'loading'
        : !normalized
          ? 'empty'
          : isValidDrawioXml(normalized)
            ? 'ready'
            : 'invalid';

    return (
      <div className={`relative w-full h-full ${className}`}>
        <div ref={containerRef} className="drawio-viewer w-full h-full" />
        {status !== 'ready' && (
          <div className="absolute inset-0 flex flex-col items-center justify-center gap-3 bg-[#F7F9FB] text-center px-6">
            {status === 'loading' && (
              <>
                <span className="w-5 h-5 rounded-full border-2 border-[#C4C5D7] border-t-[#0037B0] animate-spin" />
                <p className="text-xs text-[#8E90A0]">正在加载轻量预览...</p>
              </>
            )}
            {status === 'empty' && (
              <>
                <IconsPlaceholder />
                <p className="text-xs text-[#8E90A0]">等待 Agent 生成图表</p>
              </>
            )}
            {status === 'invalid' && (
              <>
                <p className="text-xs text-[#93000A]">XML 尚未就绪或格式不完整</p>
                <p className="text-[11px] text-[#8E90A0]">生成完成后会自动刷新，也可以先手动微调。</p>
                {onEdit && (
                  <button
                    type="button"
                    onClick={onEdit}
                    className="px-3 py-1.5 rounded-lg bg-[#0037B0] text-white text-xs font-medium hover:bg-[#1D4ED8]"
                  >
                    打开编辑器
                  </button>
                )}
              </>
            )}
            {status === 'error' && (
              <>
                <p className="text-xs text-[#93000A]">轻量预览组件加载失败</p>
                <p className="text-[11px] text-[#8E90A0]">
                  请检查 viewer-static 资源是否可访问（当前：{VIEWER_SCRIPT_URL}），
                  或直接使用完整编辑器。生产环境建议自托管 draw.io。
                </p>
                {onEdit && (
                  <button
                    type="button"
                    onClick={onEdit}
                    className="px-3 py-1.5 rounded-lg bg-[#0037B0] text-white text-xs font-medium hover:bg-[#1D4ED8]"
                  >
                    打开编辑器
                  </button>
                )}
              </>
            )}
          </div>
        )}
      </div>
    );
  },
);

function IconsPlaceholder() {
  return (
    <svg width="34" height="34" viewBox="0 0 24 24" fill="none" stroke="#8E90A0" strokeWidth="1.5" strokeLinecap="round" strokeLinejoin="round" aria-hidden="true">
      <rect x="3" y="3" width="7" height="7" rx="1" />
      <rect x="14" y="3" width="7" height="7" rx="1" />
      <rect x="3" y="14" width="7" height="7" rx="1" />
      <rect x="14" y="14" width="7" height="7" rx="1" />
    </svg>
  );
}

export default DrawioViewer;
