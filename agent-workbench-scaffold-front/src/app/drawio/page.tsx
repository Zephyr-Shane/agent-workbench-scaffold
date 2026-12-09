'use client';

import { DrawIoEmbed, DrawIoEmbedRef } from 'react-drawio';
import DrawioViewer, { DrawioViewerHandle } from '@/components/drawio/DrawioViewer';
import { useRef, useState, useEffect, useMemo, useCallback } from 'react';
import { useRouter } from 'next/navigation';
import { getUserInfo, clearUserInfo, UserType } from '@/utils/cookie';
import { agentApi, StreamEvent, DrawioNodeChunk, DrawioEdgeChunk, DrawioDoneChunk, DrawioLegacyChunk, UserChunk, StatusChunk, ErrorChunk } from '@/api/agent';
import { kernelApi } from '@/api/kernel';
import { useRunStream } from '@/hooks/useRunStream';
import { platformApi, PlatformAssetDTO } from '@/api/platform';
import {
  readOwnerScopedItem,
  writeOwnerScopedItem,
  markSessionDeleted,
  filterDeletedSessions,
  currentOwnerId,
} from '@/utils/storage';
import { AiAgentConfigResponseDTO } from '@/types/api';
import ReactMarkdown from 'react-markdown';
import remarkGfm from 'remark-gfm';
import { runtimeEnv } from '@/config/runtime-env';

// Message type definition
type MessageStep = {
  phase: string;
  label: string;
  content: string;
  status: 'running' | 'done' | 'pending';
};

type Message = {
  id: string;
  role: 'user' | 'agent';
  content: string;
  reasoning?: string;
  steps?: MessageStep[];
  timestamp: number;
  /** 本轮成果快照：图表 XML（仅内存保留，落盘前会被剥离） */
  drawIoXml?: string;
  /** 本轮成果在 platform_asset 里的快照 id（落盘只存这个引用） */
  assetId?: number;
  /** P3 内核产物 id / 版本（新链路使用；旧链路为空） */
  kernelArtifactId?: string;
  kernelVersion?: number;
  /** 本轮对应的内核 turn id，用于把历史产物精确关联回对话 */
  kernelTurnId?: string;
  /** 服务端/模型给出的图表标题（优先于用用户指令兜底） */
  kernelTitle?: string;
  /** 本轮成果规模，用于卡片摘要 */
  nodeCount?: number;
  edgeCount?: number;
  /** 本轮失败原因：在对话里以红色告警行展示（参考 opencode），不再只弹顶部 toast */
  error?: string;
  /** 用户消息携带的附件（图片 / 文本），用于气泡回显 */
  attachments?: MessageAttachment[];
  /** 用户消息显式引用的上下文（画布 / 文本 / 文件），用于气泡回显 */
  references?: MessageReference[];
  /** 用户给这一轮成果写的备注（手动笔记，随会话落盘） */
  note?: string;
};

/**
 * 输入框里的「上下文引用」。
 * 和 opencode 的引用一致：可以把画布、某句话、附件一起带进这一轮请求，
 * 每一项都以 chip 形式展示，可单独移除。
 */
type ContextRef =
  | { id: string; kind: 'canvas'; label: string; xml?: string }
  | { id: string; kind: 'text'; label: string; content: string }
  | { id: string; kind: 'file'; label: string; content: string }
  | { id: string; kind: 'image'; label: string; mimeType: string; dataBase64: string; previewUrl: string };

/** 用户消息里「这一轮带了哪些引用」的展示形态（只留元数据，落盘不会膨胀） */
type MessageReference = {
  kind: 'canvas' | 'text' | 'file';
  label: string;
  /** 文本 / 文件引用的一段预览，画布引用为空 */
  snippet?: string;
};

/** 单条引用最多携带的字符数，避免把超长文件塞进 prompt */
const CONTEXT_REF_MAX_CHARS = 6000;
/** 单个附件最大字节数（文本） */
const CONTEXT_FILE_MAX_BYTES = 256 * 1024;
/** 单个图片最大字节数（多模态会整包进模型，限制更严） */
const CONTEXT_IMAGE_MAX_BYTES = 4 * 1024 * 1024;

/** 用户消息里已发送的附件展示形态（落盘只保留元数据 + 小图 data url 可回看） */
type MessageAttachment = {
  name: string;
  mimeType: string;
  /** data url，用于气泡里回显；文本附件为空 */
  previewUrl?: string;
  /** 纯文本内容（文本附件），图片为空 */
  text?: string;
};

/** 导出目标：一个可选的图表版本（来自对话消息或当前画布） */
type ExportOption = {
  key: string;
  label: string;
  detail: string;
  xml?: string;
  assetId?: number;
  kernelArtifactId?: string;
  /** 生成/保存时间（epoch millis），用于区分同名版本 */
  createdAt?: number;
  /** 版本格式（如 drawio），用于卡片摘要 */
  format?: string;
};

// Elegant SVG Icons with consistent styling
const Icons = {
  Chat: ({ className }: { className?: string }) => (
    <svg xmlns="http://www.w3.org/2000/svg" width="20" height="20" viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="2" strokeLinecap="round" strokeLinejoin="round" className={className}>
      <path d="M21 15a2 2 0 0 1-2 2H7l-4 4V5a2 2 0 0 1 2-2h14a2 2 0 0 1 2 2z"></path>
    </svg>
  ),
  Close: ({ className }: { className?: string }) => (
    <svg xmlns="http://www.w3.org/2000/svg" width="20" height="20" viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="2" strokeLinecap="round" strokeLinejoin="round" className={className}>
      <line x1="18" y1="6" x2="6" y2="18"></line>
      <line x1="6" y1="6" x2="18" y2="18"></line>
    </svg>
  ),
  Send: ({ className }: { className?: string }) => (
    <svg xmlns="http://www.w3.org/2000/svg" width="18" height="18" viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="2" strokeLinecap="round" strokeLinejoin="round" className={className}>
      <line x1="22" y1="2" x2="11" y2="13"></line>
      <polygon points="22 2 15 22 11 13 2 9 22 2"></polygon>
    </svg>
  ),
  User: ({ className }: { className?: string }) => (
    <svg xmlns="http://www.w3.org/2000/svg" width="20" height="20" viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="2" strokeLinecap="round" strokeLinejoin="round" className={className}>
      <path d="M20 21v-2a4 4 0 0 0-4-4H8a4 4 0 0 0-4 4v2"></path>
      <circle cx="12" cy="7" r="4"></circle>
    </svg>
  ),
  Bot: ({ className }: { className?: string }) => (
    <svg xmlns="http://www.w3.org/2000/svg" width="20" height="20" viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="2" strokeLinecap="round" strokeLinejoin="round" className={className}>
      <path d="M12 2a2 2 0 0 1 2 2v2a2 2 0 0 1-2 2 2 2 0 0 1-2-2V4a2 2 0 0 1 2-2z"></path>
      <path d="M4 11v6a2 2 0 0 0 2 2h12a2 2 0 0 0 2-2v-6a2 2 0 0 0-2-2H6a2 2 0 0 0-2 2z"></path>
      <path d="M9 22v-3"></path>
      <path d="M15 22v-3"></path>
    </svg>
  ),
  Square: ({ className }: { className?: string }) => (
    <svg xmlns="http://www.w3.org/2000/svg" width="18" height="18" viewBox="0 0 24 24" fill="currentColor" className={className}>
      <rect x="6" y="6" width="12" height="12" rx="2" ry="2"></rect>
    </svg>
  ),
  Download: ({ className }: { className?: string }) => (
    <svg xmlns="http://www.w3.org/2000/svg" width="18" height="18" viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="2" strokeLinecap="round" strokeLinejoin="round" className={className}>
      <path d="M21 15v4a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2v-4"></path>
      <polyline points="7 10 12 15 17 10"></polyline>
      <line x1="12" y1="15" x2="12" y2="3"></line>
    </svg>
  ),
  Sparkles: ({ className }: { className?: string }) => (
    <svg xmlns="http://www.w3.org/2000/svg" width="18" height="18" viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="2" strokeLinecap="round" strokeLinejoin="round" className={className}>
      <path d="m12 3-1.912 5.813a2 2 0 0 1-1.275 1.275L3 12l5.813 1.912a2 2 0 0 1 1.275 1.275L12 21l1.912-5.813a2 2 0 0 1 1.275-1.275L21 12l-5.813-1.912a2 2 0 0 1-1.275-1.275L12 3Z" />
    </svg>
  ),
  Logout: ({ className }: { className?: string }) => (
    <svg xmlns="http://www.w3.org/2000/svg" width="18" height="18" viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="2" strokeLinecap="round" strokeLinejoin="round" className={className}>
      <path d="M9 21H5a2 2 0 0 1-2-2V5a2 2 0 0 1 2-2h4"></path>
      <polyline points="16 17 21 12 16 7"></polyline>
      <line x1="21" y1="12" x2="9" y2="12"></line>
    </svg>
  ),
  Layers: ({ className }: { className?: string }) => (
    <svg xmlns="http://www.w3.org/2000/svg" width="18" height="18" viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="2" strokeLinecap="round" strokeLinejoin="round" className={className}>
      <polygon points="12 2 2 7 12 12 22 7 12 2"></polygon>
      <polyline points="2 17 12 22 22 17"></polyline>
      <polyline points="2 12 12 17 22 12"></polyline>
    </svg>
  ),
  Loader: ({ className }: { className?: string }) => (
    <svg xmlns="http://www.w3.org/2000/svg" width="24" height="24" viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="2" strokeLinecap="round" strokeLinejoin="round" className={`animate-spin ${className}`}>
      <path d="M21 12a9 9 0 1 1-6.219-8.56"></path>
    </svg>
  ),
  Plus: ({ className }: { className?: string }) => (
    <svg xmlns="http://www.w3.org/2000/svg" width="20" height="20" viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="2" strokeLinecap="round" strokeLinejoin="round" className={className}>
      <line x1="12" y1="5" x2="12" y2="19"></line>
      <line x1="5" y1="12" x2="19" y2="12"></line>
    </svg>
  ),
  Trash: ({ className }: { className?: string }) => (
    <svg xmlns="http://www.w3.org/2000/svg" width="18" height="18" viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="2" strokeLinecap="round" strokeLinejoin="round" className={className}>
      <polyline points="3 6 5 6 21 6"></polyline>
      <path d="M19 6v14a2 2 0 0 1-2 2H7a2 2 0 0 1-2-2V6m3 0V4a2 2 0 0 1 2-2h4a2 2 0 0 1 2 2v2"></path>
    </svg>
  ),
  MessageSquare: ({ className }: { className?: string }) => (
    <svg xmlns="http://www.w3.org/2000/svg" width="18" height="18" viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="2" strokeLinecap="round" strokeLinejoin="round" className={className}>
      <path d="M21 15a2 2 0 0 1-2 2H7l-4 4V5a2 2 0 0 1 2-2h14a2 2 0 0 1 2 2z"></path>
    </svg>
  ),
  Search: ({ className }: { className?: string }) => (
    <svg xmlns="http://www.w3.org/2000/svg" width="18" height="18" viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="2" strokeLinecap="round" strokeLinejoin="round" className={className}>
      <circle cx="11" cy="11" r="7"></circle>
      <line x1="20" y1="20" x2="16.65" y2="16.65"></line>
    </svg>
  ),
  Folder: ({ className }: { className?: string }) => (
    <svg xmlns="http://www.w3.org/2000/svg" width="18" height="18" viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="2" strokeLinecap="round" strokeLinejoin="round" className={className}>
      <path d="M3 7a2 2 0 0 1 2-2h5l2 2h7a2 2 0 0 1 2 2v8a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2z"></path>
    </svg>
  ),
  Code: ({ className }: { className?: string }) => (
    <svg xmlns="http://www.w3.org/2000/svg" width="18" height="18" viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="2" strokeLinecap="round" strokeLinejoin="round" className={className}>
      <polyline points="16 18 22 12 16 6"></polyline>
      <polyline points="8 6 2 12 8 18"></polyline>
    </svg>
  ),
  Cloud: ({ className }: { className?: string }) => (
    <svg xmlns="http://www.w3.org/2000/svg" width="18" height="18" viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="2" strokeLinecap="round" strokeLinejoin="round" className={className}>
      <path d="M18 10h-1.26A8 8 0 1 0 9 20h9a5 5 0 0 0 0-10z"></path>
      <polyline points="9 14 11 16 15 12"></polyline>
    </svg>
  ),
  History: ({ className }: { className?: string }) => (
    <svg xmlns="http://www.w3.org/2000/svg" width="18" height="18" viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="2" strokeLinecap="round" strokeLinejoin="round" className={className}>
      <path d="M3 3v5h5"></path>
      <path d="M3.05 13A9 9 0 1 0 6 5.3L3 8"></path>
      <polyline points="12 7 12 12 16 14"></polyline>
    </svg>
  ),
  ChevronRight: ({ className }: { className?: string }) => (
    <svg xmlns="http://www.w3.org/2000/svg" width="18" height="18" viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="2" strokeLinecap="round" strokeLinejoin="round" className={className}>
      <polyline points="9 18 15 12 9 6"></polyline>
    </svg>
  ),
  AtSign: ({ className }: { className?: string }) => (
    <svg xmlns="http://www.w3.org/2000/svg" width="18" height="18" viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="2" strokeLinecap="round" strokeLinejoin="round" className={className}>
      <circle cx="12" cy="12" r="4"></circle>
      <path d="M16 8v5a3 3 0 0 0 6 0v-1a10 10 0 1 0-4 8"></path>
    </svg>
  ),
  Paperclip: ({ className }: { className?: string }) => (
    <svg xmlns="http://www.w3.org/2000/svg" width="18" height="18" viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="2" strokeLinecap="round" strokeLinejoin="round" className={className}>
      <path d="m21.44 11.05-9.19 9.19a6 6 0 0 1-8.49-8.49l8.57-8.57A4 4 0 1 1 18 8.84l-8.59 8.57a2 2 0 0 1-2.83-2.83l8.49-8.48"></path>
    </svg>
  ),
  ChevronDown: ({ className }: { className?: string }) => (
    <svg xmlns="http://www.w3.org/2000/svg" width="18" height="18" viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="2" strokeLinecap="round" strokeLinejoin="round" className={className}>
      <polyline points="6 9 12 15 18 9"></polyline>
    </svg>
  ),
  AlertTriangle: ({ className }: { className?: string }) => (
    <svg xmlns="http://www.w3.org/2000/svg" width="18" height="18" viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="2" strokeLinecap="round" strokeLinejoin="round" className={className}>
      <path d="M10.29 3.86 1.82 18a2 2 0 0 0 1.71 3h16.94a2 2 0 0 0 1.71-3L13.71 3.86a2 2 0 0 0-3.42 0z"></path>
      <line x1="12" y1="9" x2="12" y2="13"></line>
      <line x1="12" y1="17" x2="12.01" y2="17"></line>
    </svg>
  ),
  Maximize: ({ className }: { className?: string }) => (
    <svg xmlns="http://www.w3.org/2000/svg" width="18" height="18" viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="2" strokeLinecap="round" strokeLinejoin="round" className={className}>
      <polyline points="15 3 21 3 21 9"></polyline>
      <polyline points="9 21 3 21 3 15"></polyline>
      <line x1="21" y1="3" x2="14" y2="10"></line>
      <line x1="3" y1="21" x2="10" y2="14"></line>
    </svg>
  )
};

// 生成唯一 id：Date.now() 同一毫秒内可能撞车，叠加随机后缀
const genId = () => `${Date.now().toString(36)}-${Math.random().toString(36).slice(2, 8)}`;

/**
 * 落盘前剥离逐轮成果 XML：消息里只保留快照引用 assetId，
 * 内容按需从 platform_asset 拉取，避免 localStorage / messages_json 无限膨胀
 */
const serializeSession = (session: Session) => ({
  ...session,
  messages: session.messages.map((msg) => {
    const next = { ...msg };
    if (next.drawIoXml) {
      delete next.drawIoXml;
    }
    // 用户附件只保留展示信息：文本附件截断、图片仅缩略图；
    // 原图（dataBase64）不落盘，否则一张照片就会撑爆 localStorage。
    if (next.attachments) {
      next.attachments = next.attachments.map((attachment) => ({
        name: attachment.name,
        mimeType: attachment.mimeType,
        previewUrl: attachment.previewUrl,
        text: attachment.text ? attachment.text.slice(0, 200) : undefined,
      }));
    }
    return next;
  }),
});

/**
 * 清理历史脏数据：旧版本会把语义图 JSON 逐 token 拼进「思考过程」，
 * 导致展开后是一大段断行的 JSON。drawing / reviewing 步骤只保留状态，不保留这些 JSON。
 */
const repairFragmentedContent = (content: string): string => {
  if (!content) return content;
  const lines = content.split('\n');
  // 旧版每个 token 后都补了换行：行数很多且平均每行很短，说明是被拆碎的正文
  if (lines.length < 10) return content;
  const avg = content.replace(/\n/g, '').length / lines.length;
  if (avg > 12) return content;
  return content.replace(/\n(?!\n)/g, '');
};

/**
 * 把用户这一轮的指令压成一张成果卡片的标题（兜底用）。
 *
 * <p>直接截断原始 prompt 会出现「请帮我绘制一个…」「再加一个结束节点」这种
 * 既长又不像标题的文案，因此这里先去掉礼貌用语/绘图动词，再取第一个语义分句。
 * 超长时按自然标点截断，不追加省略号。</p>
 */
const toArtifactTitle = (text: string, maxLength = 24): string => {
  let cleaned = text.replace(/\s+/g, ' ').trim();
  if (!cleaned) return '';

  // 「幂等回归：画一个审批流程」这类前缀，保留冒号后真正的绘图描述
  if (/[：:]/.test(cleaned)) {
    const tail = cleaned.slice(cleaned.search(/[：:]/) + 1).trim();
    if (/^(?:请|帮我|绘制|画|生成|设计|创建|做)/.test(tail)) {
      cleaned = tail;
    }
  }

  cleaned = cleaned
    .replace(/^(?:请|麻烦|劳驾)?\s*(?:帮我|帮忙|给我)?\s*(?:绘制|画|生成|设计|创建|做)\s*(?:一张|一个|一幅|一份)?\s*/u, '')
    .replace(/^(?:一张|一个|一幅|一份)\s*/u, '')
    .trim();

  // 「再加一个结束节点」「把登录页改成…」这类修改指令不适合当标题，
  // 交给调用方回退到上一版图表的标题。
  if (/^(?:再|又)?(?:加|添加|增加|补|删|删除|去掉|移除|修改|改|调整|更新|重命名|把|将|在|给|让)/u.test(cleaned)) {
    return '';
  }

  cleaned = cleaned.replace(/[，,。；;：:！!？?]+$/u, '').trim();
  // 只取第一个自然分句，避免「包含用户、订单、商品等类」这种补充说明
  cleaned = cleaned.split(/[，,。；;]/u)[0].trim();
  cleaned = cleaned.replace(/(?:吧|呢|呀|啊|哦|嘛)$/u, '').trim();
  if (!cleaned) return '';

  if (cleaned.length > maxLength) {
    cleaned = cleaned.slice(0, maxLength);
  }
  return cleaned.trim();
};

/**
 * 从图表 XML 里提取一小段「内容指纹」：取前几个节点的标签拼起来。
 *
 * <p>用途：两轮对话都画流程图时，用户指令可能都压成同一个标题（「流程图」），
 * 但节点内容不同。标题后附上内容指纹，用户才能一眼区分「这两份到底画的是什么」。</p>
 */
const xmlContentHint = (xml: string | null | undefined, maxLabels = 3): string => {
  if (!xml) return '';
  const labels: string[] = [];
  const regex = /<mxCell[^>]*\bvalue="([^"]*)"[^>]*\bvertex="1"/g;
  let match: RegExpExecArray | null;
  while ((match = regex.exec(xml)) !== null && labels.length < maxLabels) {
    const raw = match[1]
      .replace(/&lt;/g, '<')
      .replace(/&gt;/g, '>')
      .replace(/&quot;/g, '"')
      .replace(/&apos;/g, "'")
      .replace(/&#10;/g, ' ')
      .replace(/&amp;/g, '&')
      .replace(/<[^>]+>/g, '')
      .trim();
    if (raw) labels.push(raw);
  }
  if (labels.length === 0) return '';
  const hint = labels.join('、');
  return hint.length > 28 ? `${hint.slice(0, 28)}…` : hint;
};

/** 把时间戳格式化成「MM-DD HH:mm」，用于版本区分 */
const formatVersionTime = (timestamp?: number): string => {
  if (!timestamp) return '';
  return new Date(timestamp).toLocaleString('zh-CN', {
    month: '2-digit', day: '2-digit', hour: '2-digit', minute: '2-digit',
  });
};

const sanitizeMessages = (messages: Message[]): Message[] => messages.map((msg) => {
  const next: Message = { ...msg };
  // 兼容旧缓存：历史数据里可能残留用户消息的 dataBase64，读回时清掉
  if (next.attachments) {
    next.attachments = next.attachments.map((attachment) => ({
      name: attachment.name,
      mimeType: attachment.mimeType,
      previewUrl: attachment.previewUrl,
      text: attachment.text ? attachment.text.slice(0, 200) : undefined,
    }));
  }
  if (msg.role !== 'agent' || !msg.steps?.length) return next;
  const steps = msg.steps
    .filter((step) => {
      if (step.phase !== 'drawing' && step.phase !== 'reviewing') return true;
      const compact = (step.content || '').replace(/\s+/g, '');
      if (!compact) return true;
      return !/"type":"(?:node|edge|done|drawio_node|drawio_edge|drawio_done)"/.test(compact)
        && !/"(?:from|to|shape)":/.test(compact);
    })
    .map((step) => ({ ...step, content: repairFragmentedContent(step.content) }));
  return { ...next, steps };
});

function downloadBlob(blob: Blob, filename: string) {
  const url = URL.createObjectURL(blob);
  const link = document.createElement('a');
  link.href = url;
  link.download = filename;
  document.body.appendChild(link);
  link.click();
  document.body.removeChild(link);
  URL.revokeObjectURL(url);
}

async function svgToPngBlob(svg: string, background: 'white' | 'transparent') {
  const svgBlob = new Blob([svg], { type: 'image/svg+xml;charset=utf-8' });
  const url = URL.createObjectURL(svgBlob);
  try {
    const image = new Image();
    await new Promise<void>((resolve, reject) => {
      image.onload = () => resolve();
      image.onerror = () => reject(new Error('SVG 渲染失败'));
      image.src = url;
    });
    // SVG 已经按目标倍率设置 width/height，这里按 natural size 1:1 栅格化，
    // 避免「先按 1x 生成位图再放大」导致的模糊。
    const width = Math.max(1, Math.round(image.naturalWidth || 1200));
    const height = Math.max(1, Math.round(image.naturalHeight || 800));
    if (width * height > 80_000_000) {
      throw new Error('当前图表输出尺寸过大，请选择更低的清晰度或改用 SVG 矢量导出');
    }
    const canvas = document.createElement('canvas');
    canvas.width = width;
    canvas.height = height;
    const context = canvas.getContext('2d');
    if (!context) throw new Error('浏览器不支持 Canvas 导出');
    context.imageSmoothingEnabled = true;
    context.imageSmoothingQuality = 'high';
    if (background === 'white') {
      context.fillStyle = '#FFFFFF';
      context.fillRect(0, 0, width, height);
    }
    context.drawImage(image, 0, 0, width, height);
    return await new Promise<Blob>((resolve, reject) => {
      canvas.toBlob((blob) => {
        if (blob) resolve(blob);
        else reject(new Error('PNG 生成失败'));
      }, 'image/png');
    });
  } finally {
    URL.revokeObjectURL(url);
  }
}

interface Session {
  id: string;
  backendSessionId?: string;
  groupId: string;
  title: string;
  messages: Message[];
  drawIoXml: string | null;
  lastModified: number;
  /** 用户手动微调画布的时间；有值时「当前画布」是独立于对话产物的最新版本 */
  manualEditedAt?: number;
}

interface WorkspaceGroup {
  id: string;
  name: string;
  color: string;
  backendSessionId?: string;
  createdAt: number;
}

const DEFAULT_GROUP_ID = 'default-group';
const DEFAULT_GROUP: WorkspaceGroup = {
  id: DEFAULT_GROUP_ID,
  name: '默认分组',
  color: '#0037B0',
  createdAt: Date.now(),
};

const GROUP_COLORS = ['#0037B0', '#006A63', '#8B1E1E', '#4B5563'];

export interface CustomModelConfig {
  id: string;
  name: string;
  baseUrl: string;
  apiKey: string;
  model: string;
  completionsPath: string;
  enabled: boolean;
}

export default function Home() {
  const router = useRouter();
  const runStream = useRunStream();
  const drawioRef = useRef<DrawIoEmbedRef>(null);
  const viewerRef = useRef<DrawioViewerHandle>(null);
  const exportViewerRef = useRef<DrawioViewerHandle>(null);
  const [isEditorOpen, setIsEditorOpen] = useState(false);
  const [editorXml, setEditorXml] = useState('');
  const editorDraftXmlRef = useRef('');
  const [streamingXml, setStreamingXml] = useState('');
  const [sessionSearch, setSessionSearch] = useState('');
  const [showXmlPreview, setShowXmlPreview] = useState(false);

  // Workspace groups
  const [groups, setGroups] = useState<WorkspaceGroup[]>([DEFAULT_GROUP]);
  const [currentGroupId, setCurrentGroupId] = useState(DEFAULT_GROUP_ID);
  const [showGroupModal, setShowGroupModal] = useState(false);
  const [newGroupName, setNewGroupName] = useState('');
  const [newGroupColor, setNewGroupColor] = useState(GROUP_COLORS[0]);
  const [newGroupFirstSession, setNewGroupFirstSession] = useState('');

  // Export settings
  const [showExportModal, setShowExportModal] = useState(false);
  const [exportFormat, setExportFormat] = useState<'png' | 'drawio' | 'svg'>('png');
  const [exportScale, setExportScale] = useState(2);
  const [exportBackground, setExportBackground] = useState<'white' | 'transparent'>('white');
  const [exportFileName, setExportFileName] = useState('');
  const [exportError, setExportError] = useState('');
  const [isExporting, setIsExporting] = useState(false);
  /** 当前选中的导出目标（ExportOption.key） */
  const [exportTargetKey, setExportTargetKey] = useState('');
  /** 当前导出目标的 XML；历史版本按需异步拉取 */
  const [exportTargetXml, setExportTargetXml] = useState('');
  const [exportTargetLoading, setExportTargetLoading] = useState(false);
  /** 导出内容在 1x 下的自然像素尺寸（用于展示 2x/3x 的实际输出大小） */
  const [exportBaseSize, setExportBaseSize] = useState<{ width: number; height: number } | null>(null);
  /** 导出预览缩放（只影响预览观感，不影响实际导出分辨率） */
  const [exportPreviewZoom, setExportPreviewZoom] = useState(1);
  /** 预览放大查看：隐藏左侧配置，让预览铺满弹窗（避免小图看不清） */
  const [exportPreviewExpanded, setExportPreviewExpanded] = useState(false);

  // User State
  const [currentUser, setCurrentUser] = useState('');
  /** 数据归属标识：游客统一为 guest，正式账号为 username */
  const [ownerUserId, setOwnerUserId] = useState('');
  const [ownerUserType, setOwnerUserType] = useState<UserType>('guest');

  // Chat State
  const [isChatOpen, setIsChatOpen] = useState(true);
  // 不预置空白会话/占位问候：没有会话就是空状态，由用户显式新建
  const [messages, setMessages] = useState<Message[]>([]);
  const [inputValue, setInputValue] = useState('');
  const [isSending, setIsSending] = useState(false);
  const messagesEndRef = useRef<HTMLDivElement>(null);

  /** 全局轻提示：基础设施异常（网络、鉴权、加载失败）不应写进对话正文 */
  type NoticeKind = 'error' | 'success' | 'info';
  const [notice, setNotice] = useState<{ id: number; kind: NoticeKind; message: string } | null>(null);
  const showNotice = useCallback((message: string, kind: NoticeKind = 'error') => {
    setNotice({ id: Date.now(), kind, message });
  }, []);
  useEffect(() => {
    if (!notice) return;
    const timer = window.setTimeout(() => setNotice(null), notice.kind === 'error' ? 6000 : 3500);
    return () => window.clearTimeout(timer);
  }, [notice]);

  // Stream State
  const [streamPhase, setStreamPhase] = useState<string>('');
  const [streamProgress, setStreamProgress] = useState<string>('');
  const streamAbortRef = useRef<AbortController | null>(null);
  /** 供刷新续传的 effect 读取，避免把 isSending 放进依赖导致重复订阅 */
  const isSendingRef = useRef(false);
  useEffect(() => { isSendingRef.current = isSending; }, [isSending]);
  const resumeCheckedRef = useRef<string>('');

  // Context State
  /** 本轮显式引用的上下文（画布 / 文本片段 / 附件），发送后清空 */
  const [contextRefs, setContextRefs] = useState<ContextRef[]>([]);
  /** 「添加上下文」下拉菜单 */
  const [showContextMenu, setShowContextMenu] = useState(false);
  /** 粘贴文本片段弹窗 */
  const [showTextRefModal, setShowTextRefModal] = useState(false);
  const [textRefDraft, setTextRefDraft] = useState('');
  const contextFileInputRef = useRef<HTMLInputElement>(null);
  /** 对话区里选中文字后出现的「引用这句」浮层 */
  const [selectionQuote, setSelectionQuote] = useState<{ text: string; top: number; left: number } | null>(null);
  const messagesContainerRef = useRef<HTMLDivElement>(null);
  /** 正在编辑备注的成果消息 id（null = 未编辑） */
  const [noteEditingId, setNoteEditingId] = useState<string | null>(null);
  const [noteDraft, setNoteDraft] = useState('');
  /** 编辑弹窗中的 DrawIoEmbed 是否已在客户端挂载（SSR 阶段不渲染 iframe） */
  const [canvasMounted, setCanvasMounted] = useState(false);
  useEffect(() => { setCanvasMounted(true); }, []);

  /** 编辑器 iframe 长时间空白时的提示与重试（embed.diagrams.net 在部分网络下不可达） */
  const [editorStalled, setEditorStalled] = useState(false);
  const [editorReloadKey, setEditorReloadKey] = useState(0);
  const editorReadyRef = useRef(false);
  useEffect(() => {
    if (!isEditorOpen) {
      setEditorStalled(false);
      return;
    }
    editorReadyRef.current = false;
    const timer = setTimeout(() => {
      if (!editorReadyRef.current) setEditorStalled(true);
    }, 10000);
    return () => clearTimeout(timer);
  }, [isEditorOpen, editorReloadKey]);

  // draw.io 就绪后会 postMessage 一条 init 事件，据此消除「加载失败」提示
  useEffect(() => {
    if (!isEditorOpen) return;
    const onMessage = (event: MessageEvent) => {
      try {
        const data = typeof event.data === 'string' ? JSON.parse(event.data) : event.data;
        if (data && data.event === 'init') {
          editorReadyRef.current = true;
          setEditorStalled(false);
        }
      } catch {
        // 非 draw.io 的 postMessage，忽略
      }
    };
    window.addEventListener('message', onMessage);
    return () => window.removeEventListener('message', onMessage);
  }, [isEditorOpen]);

  // ===== 侧栏拖拽调宽（中间画布始终 ≥50% 视口宽度） =====
  const [leftSidebarWidth, setLeftSidebarWidth] = useState(240);
  const [chatPanelWidth, setChatPanelWidth] = useState(380);
  const [leftSidebarCollapsed, setLeftSidebarCollapsed] = useState(false);
  const leftSidebarRef = useRef<HTMLDivElement | null>(null);
  const chatPanelRef = useRef<HTMLDivElement | null>(null);

  /** 左侧分组折叠：折叠后只保留分组标题行，会话列表收起 */
  const [collapsedGroupIds, setCollapsedGroupIds] = useState<string[]>([]);
  /** 画布当前预览的历史成果所属消息 id（空 = 跟随会话最新成果） */
  const [previewMessageId, setPreviewMessageId] = useState<string | null>(null);
  /** 画布预览的历史快照内容（来自消息内存副本或 platform_asset） */
  const [previewXml, setPreviewXml] = useState('');
  /** 预览中的服务端快照 id（platform_asset 为 number，内核产物为 uuid） */
  const [previewAssetId, setPreviewAssetId] = useState<number | string | null>(null);
  /** 当前会话在 platform_asset 里的历史快照（跨设备可恢复） */
  const [assetHistory, setAssetHistory] = useState<PlatformAssetDTO[]>([]);
  const [historyOpen, setHistoryOpen] = useState(false);
  /** 每轮成果落库后自增，触发历史列表刷新 */
  const [assetVersion, setAssetVersion] = useState(0);
  /** 每轮 run 的成本/延迟指标，按 turnId 索引（P4-10） */
  const [metricsByTurn, setMetricsByTurn] = useState<Record<string, import('@/api/kernel').KernelRunMetrics>>({});
  /**
   * 旧链路（/chat_stream）本会话最近一轮的真实用量。
   * 多 agent 串行时一轮有多次模型调用，这里记录本轮「单次最大 prompt tokens」，
   * 那才是上下文窗口真正被占用的量（而不是所有调用之和）。
   */
  const [liveUsage, setLiveUsage] = useState<{
    sessionId: string;
    promptTokens: number;
    candidatesTokens: number;
    totalTokens: number;
  } | null>(null);

  /**
   * 拖拽性能关键设计：
   * 1. 拖动期间直接改 DOM style.width（绕过 React 状态），避免每次 mousemove 触发整页重渲染；
   * 2. 拖动期间临时关闭 CSS transition（原 transition-[width] 每帧跑 300ms 过渡是卡顿主因）；
   * 3. 全屏透明遮罩捕获鼠标事件，隔离 DrawIoEmbed iframe 吞事件/重排问题；
   * 4. rAF 合帧，每帧最多一次宽度写入；
   * 5. mouseup 时才 setState 固化最终宽度（恢复受控）。
   */
  const handleSidebarDragStart = (side: 'left' | 'right', e: React.MouseEvent) => {
    e.preventDefault();
    const el = (side === 'left' ? leftSidebarRef : chatPanelRef).current;
    if (!el) return;
    const startX = e.clientX;
    const startWidth = side === 'left' ? leftSidebarWidth : chatPanelWidth;
    // 两侧合计不超过 50% 视口宽度，保证中间画布区域 ≥50%
    const otherWidth = side === 'left'
      ? (isChatOpen ? chatPanelWidth : 0)
      : (leftSidebarCollapsed ? 0 : leftSidebarWidth);
    const max = Math.max(220, Math.floor(window.innerWidth * 0.5) - otherWidth);
    const min = side === 'left' ? 180 : 300;

    // 拖动期：关过渡 + 全屏遮罩隔离 iframe
    el.style.transition = 'none';
    const overlay = document.createElement('div');
    overlay.style.cssText = 'position:fixed;inset:0;z-index:9999;cursor:col-resize;user-select:none;';
    document.body.appendChild(overlay);
    document.body.style.userSelect = 'none';

    let pendingWidth = startWidth;
    let rafId = 0;
    const applyWidth = () => { el.style.width = `${pendingWidth}px`; };
    const onMove = (ev: MouseEvent) => {
      const delta = side === 'left' ? ev.clientX - startX : startX - ev.clientX;
      pendingWidth = Math.max(min, Math.min(max, startWidth + delta));
      if (!rafId) {
        rafId = requestAnimationFrame(() => { rafId = 0; applyWidth(); });
      }
    };
    const onUp = () => {
      window.removeEventListener('mousemove', onMove);
      window.removeEventListener('mouseup', onUp);
      if (rafId) { cancelAnimationFrame(rafId); rafId = 0; }
      applyWidth();
      document.body.removeChild(overlay);
      document.body.style.userSelect = '';
      // 恢复过渡（折叠动画仍生效）并把最终宽度固化回 React 状态
      el.style.transition = '';
      if (side === 'left') setLeftSidebarWidth(pendingWidth); else setChatPanelWidth(pendingWidth);
    };
    window.addEventListener('mousemove', onMove);
    window.addEventListener('mouseup', onUp);
  };

  // Agent State
  const [agents, setAgents] = useState<AiAgentConfigResponseDTO[]>([]);
  const [selectedAgentId, setSelectedAgentId] = useState('');
  const [sessionId, setSessionId] = useState('');

  // Rename State
  const [isRenameModalOpen, setIsRenameModalOpen] = useState(false);
  const [renamingSessionId, setRenamingSessionId] = useState<string | null>(null);
  const [newSessionTitle, setNewSessionTitle] = useState('');

  // Custom API Config State
  const [showApiConfig, setShowApiConfig] = useState(false);
  const [customModels, setCustomModels] = useState<CustomModelConfig[]>([]);
  const [selectedCustomModelId, setSelectedCustomModelId] = useState<string>('default');
  
  // Temporary state for editing in modal
  const [editingModel, setEditingModel] = useState<CustomModelConfig | null>(null);

  // Session Management State
  const [sessions, setSessions] = useState<Session[]>([]);
  const [currentSessionId, setCurrentSessionId] = useState<string | null>(null);
  const currentSessionRef = useRef(currentSessionId);

  /**
   * 上下文窗口用量（参考 workbuddy：输入框上显示占用比，hover 看明细）。
   *
   * 数据来源优先级（全部是「真实 usage」，只有彻底拿不到时才退化估算）：
   * 1. 旧链路本轮流式透传的 usage：取本轮「单次最大 prompt tokens」= 上下文真实占用；
   * 2. 内核 metrics 的 contextTokens（单次最大值），没有则用 promptTokens；
   * 3. 都没有（网关没回 usage）时才按字符数估算，并明确标注为估算。
   *
   * 窗口大小默认 128k（未按模型细分时的保守值），后续接入模型目录后可换成各模型真实窗口。
   */
  const CONTEXT_WINDOW_TOKENS = 128_000;
  const contextUsage = useMemo(() => {
    let used = 0;
    let source: 'live' | 'metrics' | 'estimate' = 'metrics';

    // 1) 旧链路：本轮真实 usage（同会话才认，切换会话后不串味）
    if (liveUsage && currentSessionId && liveUsage.sessionId === String(currentSessionId)
        && liveUsage.promptTokens > 0) {
      used = liveUsage.promptTokens;
      source = 'live';
    }

    // 2) 内核链路：metrics 投影（contextTokens 优先，回退 promptTokens）
    if (source !== 'live') {
      const metrics = Object.values(metricsByTurn);
      if (metrics.length > 0) {
        const latest = metrics.reduce((acc, m) => (
          (m.turnId || '') >= (acc.turnId || '') ? m : acc
        ));
        used = Math.max(0, latest.contextTokens || latest.promptTokens || 0);
        if (used === 0) {
          source = 'estimate';
        }
      } else {
        source = 'estimate';
      }
    }

    // 3) 兜底：按字符数估算（仅当模型没回 usage）
    if (source === 'estimate') {
      let chars = inputValue.trim().length;
      for (const msg of messages) {
        chars += (msg.content || '').length;
        chars += (msg.reasoning || '').length;
        if (msg.steps) {
          for (const step of msg.steps) chars += (step.content || '').length;
        }
      }
      used = Math.round(chars / 4);
    }
    if (used <= 0) return null;
    const windowSize = CONTEXT_WINDOW_TOKENS;
    const ratio = Math.min(1, used / windowSize);
    return {
      used,
      windowSize,
      ratio,
      percent: Math.round(ratio * 100),
      source,
    };
  }, [liveUsage, currentSessionId, metricsByTurn, messages, inputValue]);

  // 分组是否已从 localStorage 读回。在读完之前绝不写回，否则挂载时的初始值
  // [DEFAULT_GROUP] 会把用户已保存的分组覆盖掉（表现为「新建的分组不见了」）。
  // 必须用 state 而不是 ref：同一轮提交里 load → save 会顺序执行，ref 挡不住覆盖。
  const [groupsHydrated, setGroupsHydrated] = useState(false);

  // Load workspace groups from localStorage
  useEffect(() => {
    const savedGroups = readOwnerScopedItem('drawio_groups');
    if (savedGroups) {
      try {
        const parsed = JSON.parse(savedGroups) as WorkspaceGroup[];
        if (Array.isArray(parsed)) {
          const normalized = parsed.filter((group) => group && group.id && group.name);
          const nextGroups = normalized.some((group) => group.id === DEFAULT_GROUP_ID)
            ? normalized
            : [DEFAULT_GROUP, ...normalized];
          if (nextGroups.length > 0) {
            setGroups(nextGroups);
            setCurrentGroupId((current) => (
              nextGroups.some((group) => group.id === current) ? current : nextGroups[0].id
            ));
          }
        }
      } catch (e) {
        console.error('Failed to parse workspace groups:', e);
      }
    }
    setGroupsHydrated(true);
  }, []);

  // Save workspace groups to localStorage
  useEffect(() => {
    // 读回之前不写：避免用初始默认分组覆盖已保存的真实分组
    if (!groupsHydrated) return;
    try {
      writeOwnerScopedItem('drawio_groups', JSON.stringify(groups));
    } catch (e) {
      console.error('Failed to save workspace groups:', e);
    }
  }, [groups, groupsHydrated]);

  // Load / save collapsed groups (折叠状态跟随用户，刷新后保持)
  useEffect(() => {
    const saved = readOwnerScopedItem('drawio_collapsed_groups');
    if (!saved) return;
    try {
      const parsed = JSON.parse(saved);
      if (Array.isArray(parsed)) {
        setCollapsedGroupIds(parsed.filter((id): id is string => typeof id === 'string'));
      }
    } catch (e) {
      console.error('Failed to parse collapsed groups:', e);
    }
  }, []);

  useEffect(() => {
    try {
      writeOwnerScopedItem('drawio_collapsed_groups', JSON.stringify(collapsedGroupIds));
    } catch (e) {
      console.error('Failed to save collapsed groups:', e);
    }
  }, [collapsedGroupIds]);

  // Update ref
  useEffect(() => {
    currentSessionRef.current = currentSessionId;
  }, [currentSessionId]);

  // 会话是否已从 localStorage 读回；读回前不写，避免初始空数组覆盖真实数据
  // （同样地，用户删空会话后也能正确持久化空列表）
  const [sessionsHydrated, setSessionsHydrated] = useState(false);

  // Load sessions from localStorage
  useEffect(() => {
    const savedSessions = readOwnerScopedItem('drawio_sessions');
    if (savedSessions) {
      try {
        const rawParsed = JSON.parse(savedSessions) as Session[];
        // 清理原型遗留的后端会话 id（如 demo-viewer）：该会话在后端不存在，继续复用会 500，
        // 置空后下次发送消息会自动重建后端会话
        const LEGACY_BACKEND_SESSION_IDS = ['demo-viewer'];
        const parsed = rawParsed.map((session) => ({
          ...session,
          groupId: session.groupId || DEFAULT_GROUP_ID,
          messages: sanitizeMessages(session.messages || []),
          backendSessionId: session.backendSessionId && LEGACY_BACKEND_SESSION_IDS.includes(session.backendSessionId)
            ? undefined
            : session.backendSessionId,
        }));
        // 历史数据可能存在同一毫秒创建导致重复 id 的会话，去重保留最新的
        const seenIds = new Set<string>();
        const deduped = parsed
          .sort((a, b) => b.lastModified - a.lastModified)
          .filter((s) => (seenIds.has(s.id) ? false : (seenIds.add(s.id), true)))
          // 清理脏会话：既没有用户消息、也没有可回看的成果引用（只剩一条问候语）。
          // 这类会话通常是历史 bug / 重启操作留下的空壳，切换时看起来「对话都一样」。
          .filter((s) => {
            const hasUser = s.messages?.some((m) => m.role === 'user');
            const hasArtifactRef = s.messages?.some((m) => m.role === 'agent' && (m.assetId || m.kernelArtifactId));
            return Boolean(hasUser || hasArtifactRef);
          });
        setSessions(filterDeletedSessions('drawio', deduped));
        // 只恢复「显式指定」的会话：sessionStorage（工作台「最近创作」跳转传入）或旧 ?id= 链接；
        // 不做隐式选中 —— 进页面一律是空态，由用户自己点会话
        const storedId = (() => { try { const v = sessionStorage.getItem('ai_agent_restore_session_id'); if (v) sessionStorage.removeItem('ai_agent_restore_session_id'); return v; } catch { return null; } })();
        const targetId = storedId || new URLSearchParams(window.location.search).get('id');
        const target = targetId ? parsed.find((s: Session) => String(s.id) === targetId) : undefined;
        if (target) {
          setCurrentSessionId(target.id);
          setCurrentGroupId(target.groupId || DEFAULT_GROUP_ID);
          setMessages(target.messages);
          setSessionId(target.backendSessionId || '');
        }
        if (window.location.search.includes('id=')) {
          // Clean up the URL so refreshing doesn't depend on the stale id
          window.history.replaceState({}, '', window.location.pathname);
        }
      } catch (e) {
        console.error('Failed to parse sessions:', e);
      }
    }
    setSessionsHydrated(true);
  }, []);

  // Save sessions to localStorage whenever they change
  useEffect(() => {
    // 读回之前不写：避免初始空数组覆盖已保存的会话
    if (!sessionsHydrated) return;
    try {
      writeOwnerScopedItem('drawio_sessions', JSON.stringify(sessions.map(serializeSession)));
    } catch (e) {
      console.error('Failed to save sessions to localStorage:', e);
    }
  }, [sessions, sessionsHydrated]);

  // Update current session messages and backendSessionId when they change
  useEffect(() => {
    if (currentSessionId) {
      setSessions(prev => prev.map(session => {
        if (session.id === currentSessionId) {
          return {
            ...session,
            messages,
            backendSessionId: sessionId,
            // Update title if it's the default "New Chat" and we have a user message。
            // 不要直接截原 prompt：去掉「请帮我绘制一个」等指令词后会短很多，也更容易辨认。
            title: session.title === 'New Chat' && messages.find(m => m.role === 'user')
              ? (toArtifactTitle(messages.find(m => m.role === 'user')?.content || '') || 'New Chat')
              : session.title
          };
        }
        return session;
      }));
    }
  }, [messages, currentSessionId, sessionId]);

  const createNewSession = (backendId = '', targetGroupId = currentGroupId, initialTitle = 'New Chat') => {
    const newSession: Session = {
      id: genId(),
      backendSessionId: backendId,
      groupId: targetGroupId,
      title: initialTitle,
      messages: [{
        id: genId(),
        role: 'agent',
        content: '你好！我是你的智能架构助手。请选择左侧会话或直接描述你的绘图需求。',
        timestamp: Date.now()
      }],
      drawIoXml: null,
      lastModified: Date.now()
    };

    setSessions(prev => [newSession, ...prev.filter((session) => {
      // 顺手清掉之前被丢弃的空会话（只有问候语，没有用户消息也没有成果引用），
      // 避免默认分组里堆积多个「内容一样」的空壳
      const hasUser = session.messages?.some((m) => m.role === 'user');
      const hasArtifactRef = session.messages?.some((m) => m.role === 'agent' && (m.assetId || m.kernelArtifactId));
      return Boolean(hasUser || hasArtifactRef);
    })]);
    setCurrentSessionId(newSession.id);
    setCurrentGroupId(targetGroupId);
    setMessages(newSession.messages);
    setSessionId(backendId);
    setStreamingXml('');
    setPreviewMessageId(null);
    setPreviewXml('');
    setPreviewAssetId(null);
  };

  const handleSwitchSession = (targetSessionId: string) => {
    if (targetSessionId === currentSessionId) return;
    loadSession(targetSessionId);
  };

  const loadSession = (targetSessionId: string) => {
    const session = sessions.find(s => s.id === targetSessionId);
    if (session) {
        setCurrentSessionId(targetSessionId);
        setCurrentGroupId(session.groupId || DEFAULT_GROUP_ID);
        setMessages(session.messages);
        setSessionId(session.backendSessionId || '');
        setStreamingXml('');
        setPreviewMessageId(null);
        setPreviewXml('');
        setPreviewAssetId(null);
        // 上下文用量属于「某个会话的最近一轮」，切会话后必须清掉，避免串味
        setLiveUsage(null);
    }
  };

  const handleDeleteSession = (e: React.MouseEvent, sessionIdToDelete: string) => {
    e.stopPropagation();
    const newSessions = sessions.filter(s => s.id !== sessionIdToDelete);
    setSessions(newSessions);
    writeOwnerScopedItem('drawio_sessions', JSON.stringify(newSessions.map(serializeSession)));
    // 打墓碑：后端删除是异步的，若「删除」与「拉取合并」竞争，被删会话会从远端复活
    markSessionDeleted('drawio', sessionIdToDelete);
    // 同步删除后端持久化记录；同时带上内核 conversationId，让后端级联清理内核会话与产物
    if (ownerUserId) {
      const conversationId = kernelApi.peekConversation(String(sessionIdToDelete)) || undefined;
      platformApi.sessionDelete(sessionIdToDelete, ownerUserId, conversationId).catch(() => {});
      kernelApi.forgetConversation(String(sessionIdToDelete));
    }

    if (currentSessionId === sessionIdToDelete) {
      // 不自动跳到别的会话：回到空态，由用户自己点选
      setCurrentSessionId(null);
      setMessages([]);
      setSessionId('');
      setStreamingXml('');
      setPreviewMessageId(null);
      setPreviewXml('');
      setPreviewAssetId(null);
    }
  };

  const handleSwitchGroup = (groupId: string) => {
    setCurrentGroupId(groupId);
    // 不自动选中会话：当前会话属于该分组就保持，否则回到空态等用户点选
    const current = sessions.find((session) => String(session.id) === String(currentSessionId));
    if (current && (current.groupId || DEFAULT_GROUP_ID) === groupId) return;
    setCurrentSessionId(null);
    setMessages([]);
    setSessionId('');
    setStreamingXml('');
  };

  const toggleGroupCollapsed = (groupId: string) => {
    setCollapsedGroupIds((prev) => (
      prev.includes(groupId) ? prev.filter((id) => id !== groupId) : [...prev, groupId]
    ));
  };

  const handleCreateGroup = () => {
    if (!newGroupName.trim()) return;
    const group: WorkspaceGroup = {
      id: genId(),
      name: newGroupName.trim(),
      color: newGroupColor,
      createdAt: Date.now(),
    };
    setGroups((prev) => [...prev, group]);
    setCurrentGroupId(group.id);
    setShowGroupModal(false);
    setNewGroupName('');
    setNewGroupColor(GROUP_COLORS[0]);
    if (newGroupFirstSession.trim()) {
      finalizeNewChat(group.id, newGroupFirstSession.trim());
    } else {
      setCurrentSessionId(null);
      setMessages([]);
      setSessionId('');
      setStreamingXml('');
    }
    setNewGroupFirstSession('');
  };

  const handleDoubleClickSession = (session: Session) => {
    setRenamingSessionId(session.id);
    setNewSessionTitle(session.title);
    setIsRenameModalOpen(true);
  };

  const handleRenameSave = () => {
    if (renamingSessionId && newSessionTitle.trim()) {
      setSessions(prev => prev.map(s => 
        s.id === renamingSessionId ? { ...s, title: newSessionTitle.trim() } : s
      ));
      setIsRenameModalOpen(false);
      setRenamingSessionId(null);
      setNewSessionTitle('');
    }
  };

  /**
   * 保存自定义模型列表。
   *
   * @param models     新的模型列表
   * @param selectedId 这次要标记为「当前选中」的模型 id（默认沿用当前选中）。
   *                   必须显式传入：`setSelectedCustomModelId` 是异步的，紧接着读取
   *                   state 拿到的还是旧值，会漏标选中。
   */
  const saveCustomModels = (models: CustomModelConfig[], selectedId?: string) => {
    setCustomModels(models);
    writeOwnerScopedItem('ai_agent_custom_models', JSON.stringify(models));
    // 正式账号：同步落库归属到账号；游客仅存浏览器本地不落库
    if (ownerUserType === 'official' && ownerUserId) {
      const currentSelected = selectedId ?? selectedCustomModelId;
      platformApi.modelConfigSave(ownerUserId, models.map((m) => ({
        configKey: m.id,
        name: m.name,
        baseUrl: m.baseUrl,
        apiKey: m.apiKey,
        completionsPath: m.completionsPath,
        model: m.model,
        enabled: m.enabled,
        // 记录「当前选中」：否则刷新后 list 里没有任何 selected，选中状态会丢失
        selected: m.id === currentSelected,
      }))).catch(() => {});
    }
  };

  /** 切换当前模型：本地记住选择，正式账号还要把 selected 落库，刷新后才能恢复 */
  const selectCustomModel = (modelId: string) => {
    setSelectedCustomModelId(modelId);
    writeOwnerScopedItem('ai_agent_selected_model', modelId);
    if (ownerUserType === 'official' && ownerUserId && customModels.length > 0) {
      platformApi.modelConfigSave(ownerUserId, customModels.map((m) => ({
        configKey: m.id,
        name: m.name,
        baseUrl: m.baseUrl,
        apiKey: m.apiKey,
        completionsPath: m.completionsPath,
        model: m.model,
        enabled: m.enabled,
        selected: m.id === modelId,
      }))).catch(() => {});
    }
  };

  const handleAddNewModel = () => {
    setEditingModel({
      id: genId(),
      name: '新模型',
      baseUrl: 'https://api.openai.com',
      apiKey: '',
      model: 'gpt-4o',
      completionsPath: 'v1/chat/completions',
      enabled: true
    });
  };

  const handleSaveEditingModel = () => {
    if (!editingModel) return;
    const exists = customModels.some(m => m.id === editingModel.id);
    let newModels;
    if (exists) {
      newModels = customModels.map(m => m.id === editingModel.id ? editingModel : m);
    } else {
      newModels = [...customModels, editingModel];
    }
    saveCustomModels(newModels, editingModel.id);
    // 保存后自动切换到该模型（selected 已在 saveCustomModels 里一起落库）
    setSelectedCustomModelId(editingModel.id);
    writeOwnerScopedItem('ai_agent_selected_model', editingModel.id);
    setEditingModel(null);
  };

  const handleDeleteModel = (id: string) => {
    const newModels = customModels.filter(m => m.id !== id);
    const deletingSelected = selectedCustomModelId === id;
    saveCustomModels(newModels, deletingSelected ? 'default' : selectedCustomModelId);
    if (ownerUserType === 'official' && ownerUserId) {
      platformApi.modelConfigDelete(ownerUserId, id).catch(() => {});
    }
    if (deletingSelected) {
      setSelectedCustomModelId('default');
      writeOwnerScopedItem('ai_agent_selected_model', 'default');
    }
  };

  const scrollToBottom = () => {
    messagesEndRef.current?.scrollIntoView({ behavior: "smooth" });
  };

  useEffect(() => {
    scrollToBottom();
  }, [messages, isChatOpen]);

  /**
   * 对话区选中文字 → 浮层「引用这句」。
   *
   * <p>只认落在对话容器内的选区，避免选择侧栏 / 输入框时误弹。
   * 浮层用绝对定位挂在滚动容器里，所以坐标要加上 scrollTop。</p>
   */
  const handleMessagesMouseUp = () => {
    const container = messagesContainerRef.current;
    if (!container) return;
    const selection = window.getSelection();
    if (!selection || selection.isCollapsed || selection.rangeCount === 0) {
      setSelectionQuote(null);
      return;
    }
    const text = selection.toString().trim();
    if (!text) {
      setSelectionQuote(null);
      return;
    }
    const range = selection.getRangeAt(0);
    if (!container.contains(range.commonAncestorContainer)) {
      setSelectionQuote(null);
      return;
    }
    const rect = range.getBoundingClientRect();
    const containerRect = container.getBoundingClientRect();
    setSelectionQuote({
      text: text.length > CONTEXT_REF_MAX_CHARS ? text.slice(0, CONTEXT_REF_MAX_CHARS) : text,
      top: rect.bottom - containerRect.top + container.scrollTop + 6,
      left: Math.min(Math.max(rect.left - containerRect.left + rect.width / 2, 70), Math.max(containerRect.width - 70, 70)),
    });
  };

  /** 把选中文字加入本轮引用，并清掉浮层与选区 */
  const quoteSelection = () => {
    if (!selectionQuote) return;
    addTextContextRef(selectionQuote.text, selectionQuote.text.length > 24
      ? `${selectionQuote.text.slice(0, 24)}…`
      : selectionQuote.text);
    setSelectionQuote(null);
    window.getSelection()?.removeAllRanges();
  };

  /** 打开某条成果消息的备注编辑 */
  const startEditNote = (message: Message) => {
    setNoteEditingId(message.id);
    setNoteDraft(message.note || '');
  };

  /** 保存备注到消息（随会话落盘） */
  const saveNote = (messageId: string) => {
    const note = noteDraft.trim();
    setMessages((prev) => prev.map((msg) => (msg.id === messageId
      ? { ...msg, note: note || undefined }
      : msg)));
    setNoteEditingId(null);
    setNoteDraft('');
  };

  // Check Login & Load Agents
  useEffect(() => {
    const userInfo = getUserInfo();
    if (!userInfo || !userInfo.user) {
      router.push('/login');
      return;
    }
    const isOfficial = userInfo.userType === 'official';
    // 归属标识统一从 storage 取：旧游客 cookie（user=guest）也会被纠正为 guest_<deviceId>，
    // 保证前端本地桶与后端会话桶一致
    const ownerId = currentOwnerId();
    setOwnerUserType(isOfficial ? 'official' : 'guest');
    setOwnerUserId(ownerId);
    setCurrentUser(userInfo.displayName || (isOfficial ? userInfo.user : '游客'));

    // Load Custom Models：游客仅浏览器本地；正式账号以后端为准（本地仅作缓存降级）
    if (isOfficial) {
      platformApi.modelConfigList(ownerId).then((list) => {
        const models: CustomModelConfig[] = list.map((c) => ({
          id: c.configKey,
          name: c.name,
          baseUrl: c.baseUrl || '',
          apiKey: c.apiKey || '',
          model: c.model || '',
          completionsPath: c.completionsPath || 'v1/chat/completions',
          enabled: c.enabled !== false,
        }));
        setCustomModels(models);
        const selected = list.find((c) => c.selected);
        if (selected) {
          setSelectedCustomModelId(selected.configKey);
          writeOwnerScopedItem('ai_agent_selected_model', selected.configKey);
        }
      }).catch(() => {
        const savedModels = readOwnerScopedItem('ai_agent_custom_models');
        if (savedModels) {
          try { setCustomModels(JSON.parse(savedModels)); } catch (e) {}
        }
      });
    } else {
      const savedModels = readOwnerScopedItem('ai_agent_custom_models');
      if (savedModels) {
        try {
          setCustomModels(JSON.parse(savedModels));
        } catch (e) {}
      }
      const savedSelected = readOwnerScopedItem('ai_agent_selected_model');
      if (savedSelected) {
        setSelectedCustomModelId(savedSelected);
      }
    }

    // Load Agents
    const loadAgents = async () => {
      try {
        const res = await agentApi.queryAiAgentConfigList();
        setAgents(res.data || []);
        if (res.data && res.data.length > 0) {
          // 绘图工作台默认锁定 Draw.io 智能体；
          // 缓存的上次选择仅在它也是绘图类智能体时才恢复，
          // 避免历史缓存（如误选过 PPT 智能体）导致本页一直跑错工作流
          const isDrawType = (a: AiAgentConfigResponseDTO) =>
            a.agentName?.toLowerCase().includes('draw') || a.agentDesc?.toLowerCase().includes('draw');
          const drawAgent = res.data.find(isDrawType);
          const lastAgentId = localStorage.getItem('ai_agent_last_agent');
          const lastAgent = lastAgentId ? res.data.find(a => a.agentId === lastAgentId) : null;
          if (lastAgent && isDrawType(lastAgent)) {
            setSelectedAgentId(lastAgent.agentId);
          } else if (drawAgent) {
            setSelectedAgentId(drawAgent.agentId);
          } else {
            setSelectedAgentId(res.data[0].agentId);
          }
        }
      } catch (error) {
        console.error('Failed to load agents:', error);
        showNotice('智能体列表加载失败，请检查后端服务是否启动。', 'error');
      }
    };
    loadAgents();
  }, [router, showNotice]);

  // 本地会话快照（供合并逻辑读取，避免把 sessions 加入合并 effect 依赖导致重复拉取）
  const sessionsRef = useRef<Session[]>([]);
  useEffect(() => { sessionsRef.current = sessions; }, [sessions]);

  // ===== 会话持久化：拉取后端会话并与浏览器本地缓存合并（后端较新则覆盖） =====
  useEffect(() => {
    if (!ownerUserId) return;
    let cancelled = false;
    platformApi.sessionList(ownerUserId, 'drawio').then((remote) => {
      if (cancelled) return;
      const parseMessages = (raw?: string): Message[] => {
        if (!raw) return [];
        try {
          const arr = JSON.parse(raw);
          return sanitizeMessages(Array.isArray(arr) ? arr : []);
        } catch {
          return [];
        }
      };
      // 合并基准必须是「本地已有会话」：合并 effect 与初始化 effect 可能同时跑，
      // 此时 sessionsRef 还是空的，直接用空基准会把本地会话整体覆盖掉（表现为「只剩一条对话」）
      const local = sessionsRef.current.length > 0
        ? sessionsRef.current
        : (() => {
            try {
              const raw = readOwnerScopedItem('drawio_sessions');
              const parsedLocal = raw ? JSON.parse(raw) : [];
              return Array.isArray(parsedLocal) ? parsedLocal as Session[] : [];
            } catch {
              return [];
            }
          })();
      const map = new Map<string, Session>(local.map((s) => [String(s.id), s]));
      for (const r of remote) {
        const existing = map.get(r.sessionKey);
        const remoteTime = r.lastModified || 0;
        if (!existing) {
          const remoteMessages = parseMessages(r.messagesJson);
          const remoteXml = r.drawioXml || '';
          // 跳过后端中的空白占位会话（历史 bug 遗留）
          if (!remoteMessages.some((m) => m.role === 'user') && !remoteXml) continue;
          map.set(r.sessionKey, {
            id: r.sessionKey,
            backendSessionId: r.backendSessionId || '',
            groupId: DEFAULT_GROUP_ID,
            title: r.title || 'New Chat',
            messages: remoteMessages,
            drawIoXml: remoteXml,
            manualEditedAt: r.manualEditedAt,
            lastModified: remoteTime,
          });
        } else if (remoteTime > existing.lastModified) {
          const remoteMessages = parseMessages(r.messagesJson);
          map.set(r.sessionKey, {
            ...existing,
            backendSessionId: r.backendSessionId || existing.backendSessionId,
            title: r.title || existing.title,
            messages: remoteMessages.length > 0 ? remoteMessages : existing.messages,
            drawIoXml: r.drawioXml || existing.drawIoXml,
            manualEditedAt: r.manualEditedAt ?? existing.manualEditedAt,
            lastModified: remoteTime,
          });
        }
      }
      const mergedAll = Array.from(map.values()).sort((a, b) => b.lastModified - a.lastModified);
      // 只过滤「既无用户消息、也无成果引用」的空白占位会话；有内容的会话一律保留。
      // 不能按 backendSessionId 去重 —— 多个本地会话可能复用同一个后端会话，去重会直接吞掉用户的对话历史
      const currentId = currentSessionRef.current;
      const merged = filterDeletedSessions('drawio', mergedAll.filter((s) => (
        s.messages.some((m) => m.role === 'user')
        || s.messages.some((m) => m.role === 'agent' && (m.assetId || m.kernelArtifactId))
        || String(s.id) === String(currentId)
      )));
      setSessions(merged);

      // 不自动选中任何会话：会话列表只负责展示，选中由用户点击决定
      // 两侧都空时不自动新建会话：保持空状态，等用户显式新建
    }).catch(() => {
      // 后端不可用：本地有缓存就用缓存，没有就保持空状态
    });
    return () => { cancelled = true; };
  }, [ownerUserId]);

  // ===== 会话持久化：当前会话内容变更后防抖保存到后端（游客归档到 guest_<deviceId>） =====
  useEffect(() => {
    if (!ownerUserId || !currentSessionId) return;
    const session = sessions.find((s) => String(s.id) === String(currentSessionId));
    if (!session) return;
    const timer = setTimeout(() => {
      platformApi.sessionSave({
        sessionKey: String(session.id),
        userId: ownerUserId,
        userType: ownerUserType,
        agentType: 'drawio',
        agentId: selectedAgentId || undefined,
        backendSessionId: session.backendSessionId || undefined,
        kernelConversationId: kernelApi.peekConversation(String(session.id)) || undefined,
        title: session.title,
        messagesJson: JSON.stringify(serializeSession(session).messages),
        drawioXml: session.drawIoXml || '',
        manualEditedAt: session.manualEditedAt,
        lastModified: session.lastModified || Date.now(),
      }).catch(() => {});
    }, 1500);
    return () => clearTimeout(timer);
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [sessions, currentSessionId, ownerUserId]);

  const handleLogout = () => {
    platformApi.logout().catch(() => {});
    clearUserInfo();
    router.push('/login');
  };

  const finalizeNewChat = async (targetGroupId = currentGroupId, initialTitle = 'New Chat') => {
    if (!selectedAgentId || !currentUser) return;

    const group = groups.find((item) => item.id === targetGroupId);
    const groupBackendSessionId = group?.backendSessionId
      || sessions.find((session) => session.groupId === targetGroupId && session.backendSessionId)?.backendSessionId;

    if (groupBackendSessionId) {
      createNewSession(groupBackendSessionId, targetGroupId, initialTitle);
      setGroups((prev) => prev.map((item) => (
        item.id === targetGroupId ? { ...item, backendSessionId: groupBackendSessionId } : item
      )));
      setInputValue('');
      return;
    }

    try {
        const res = await agentApi.createSession(selectedAgentId, ownerUserId || currentUser);
        setGroups((prev) => prev.map((item) => (
          item.id === targetGroupId ? { ...item, backendSessionId: res.data.sessionId } : item
        )));
        createNewSession(res.data.sessionId, targetGroupId, initialTitle);
        setInputValue('');
    } catch (error) {
        console.error('Failed to create new session:', error);
    }
  };

  const handleNewChat = async () => {
     finalizeNewChat(currentGroupId);
  };

  const handleStopStream = () => {
    if (streamAbortRef.current) {
      // 内核链路：只有用户显式停止才取消服务端 run；单纯 abort 只停止读取事件流
      runStream.stop();
      streamAbortRef.current.abort();
      streamAbortRef.current = null;
    }
    setIsSending(false);
    setStreamPhase('');
    setStreamProgress('');
    setMessages(prev => [...prev, {
      id: genId(),
      role: 'agent',
      content: '⚠️ 已停止生成。',
      timestamp: Date.now()
    }]);
  };

  const performSendMessage = async (
    displayContent: string,
    apiContent: string,
    retried = false,
    overrideSessionId?: string,
    extra?: {
      attachments?: { name: string; mimeType: string; dataBase64: string }[];
      displayAttachments?: MessageAttachment[];
      references?: MessageReference[];
    }
  ) => {
    if (!selectedAgentId) {
      setMessages(prev => [...prev, {
        id: genId(),
        role: 'agent',
        content: '请先选择一个智能体。',
        timestamp: Date.now()
      }]);
      setIsSending(false);
      return;
    }

    setIsSending(true);
    const kernelEnabled = kernelApi.isDrawioKernelEnabled();

    const userMsg: Message = {
      id: genId(),
      role: 'user',
      content: displayContent,
      timestamp: Date.now(),
      attachments: extra?.displayAttachments && extra.displayAttachments.length > 0
        ? extra.displayAttachments
        : undefined,
      references: extra?.references && extra.references.length > 0
        ? extra.references
        : undefined,
    };
    
    const agentMsgId = Date.now().toString() + '-agent';
    const initialAgentMsg: Message = {
      id: agentMsgId,
      role: 'agent',
      content: '',
      reasoning: '',
      steps: [],
      timestamp: Date.now()
    };

    setMessages(prev => [...prev, userMsg, initialAgentMsg]);

    try {
      // 1. Ensure Session（内核链路自己管理 conversation，无需预建 ADK session）
      let activeBackendSessionId = overrideSessionId || sessionId;
      if (!activeBackendSessionId && !kernelEnabled) {
        const sessionRes = await agentApi.createSession(selectedAgentId, ownerUserId || currentUser);
        activeBackendSessionId = sessionRes.data.sessionId;
        setSessionId(activeBackendSessionId);
      }

      // Update session lastModified
      setSessions(prev => prev.map(session => {
        if (session.id === currentSessionId) {
          return { ...session, lastModified: Date.now() };
        }
        return session;
      }));

      // 2. Send Message via Stream
      setStreamPhase('connecting');
      setStreamProgress('正在连接...');

      // Track incremental merge state
      let nodeCount = 0;
      let edgeCount = 0;
      let hasIncrementalContent = false;
      let finalXml = '';
      let kernelArtifactId = '';
      let kernelArtifactVersion: number | undefined;
      let agentTextContent = ''; // For non-drawio user-type responses
      let receivedDrawioDone = false;
      let accumulatedNodes: string[] = []; // To hold incrementally added nodes
      let accumulatedEdges: string[] = []; // To hold incrementally added edges
      
      let accumulatedReasoning = '';
      let accumulatedContent = '';
      const accumulatedSteps: MessageStep[] = [];

      // Helper to update steps
      const updateStep = (phaseStr: string, phaseText: string, contentToAdd: string, isDone: boolean = false) => {
          const stepIndex = accumulatedSteps.findIndex(s => s.phase === phaseStr);
          if (stepIndex >= 0) {
              if (contentToAdd) {
                  accumulatedSteps[stepIndex].content += contentToAdd + '\n';
              }
              if (isDone) {
                  accumulatedSteps[stepIndex].status = 'done';
              }
          } else {
              // Mark previous running steps as done
              accumulatedSteps.forEach(s => { if (s.status === 'running') s.status = 'done'; });
              accumulatedSteps.push({
                  phase: phaseStr,
                  label: phaseText,
                  content: contentToAdd ? contentToAdd + '\n' : '',
                  status: isDone ? 'done' : 'running'
              });
          }
      };

      // 流式 token / thought 是「片段」而不是整行，必须原样拼接。
      // 之前每个片段都补一个换行，导致思考过程被拆成大量断行、看起来像是截断。
      const appendStepText = (phaseStr: string, phaseText: string, text: string) => {
          if (!text) return;
          const stepIndex = accumulatedSteps.findIndex(s => s.phase === phaseStr);
          if (stepIndex >= 0) {
              accumulatedSteps[stepIndex].content += text;
          } else {
              accumulatedSteps.forEach(s => { if (s.status === 'running') s.status = 'done'; });
              accumulatedSteps.push({
                  phase: phaseStr,
                  label: phaseText,
                  content: text,
                  status: 'running'
              });
          }
      };

      // ===== UI 更新批量刷新（节流） =====
      // 流式事件（token/status/node）到达速度远快于本页面的渲染速度，
      // 每个事件都 setState 会堆积嵌套更新，触发 React "Maximum update depth exceeded"。
      // 这里缓存最新值，最多每 ~120ms 刷一次 React 状态，流结束时统一 flush。
      let messageFlushTimer: ReturnType<typeof setTimeout> | null = null;
      let progressFlushTimer: ReturnType<typeof setTimeout> | null = null;
      let drawioLoadTimer: ReturnType<typeof setTimeout> | null = null;
      let pendingDrawioXml = '';
      let latestProgress = '';
      let noResponseNotified = false;
      /** 后端在流里明确回了 error chunk（如会话不存在），用于触发一次会话自愈重试 */
      let sawStreamError = false;
      /** 最近一次流内错误文案，用于在对话里展示红色告警行 */
      let streamErrorMessage = '';

      const applyMessageState = () => {
        setMessages(prev => prev.map(m => m.id === agentMsgId
          ? { ...m, content: accumulatedContent, reasoning: accumulatedReasoning, steps: [...accumulatedSteps] }
          : m));
      };

      const scheduleMessageUpdate = () => {
        if (messageFlushTimer) return;
        messageFlushTimer = setTimeout(() => {
          messageFlushTimer = null;
          applyMessageState();
        }, 120);
      };

      const flushMessageNow = () => {
        if (messageFlushTimer) { clearTimeout(messageFlushTimer); messageFlushTimer = null; }
        applyMessageState();
      };

      const scheduleProgressUpdate = (text: string) => {
        latestProgress = text;
        if (progressFlushTimer) return;
        progressFlushTimer = setTimeout(() => {
          progressFlushTimer = null;
          setStreamProgress(latestProgress);
        }, 150);
      };

      const flushProgressNow = () => {
        if (progressFlushTimer) { clearTimeout(progressFlushTimer); progressFlushTimer = null; }
        setStreamProgress(latestProgress);
      };

      const loadDrawioXmlNow = (xml: string) => {
        if (currentSessionId === currentSessionRef.current) {
          setStreamingXml(xml);
        }
      };

      const cancelDrawioLoad = () => {
        if (drawioLoadTimer) { clearTimeout(drawioLoadTimer); drawioLoadTimer = null; }
        pendingDrawioXml = '';
      };

      const scheduleDrawioLoad = (xml: string) => {
        pendingDrawioXml = xml;
        if (drawioLoadTimer) return;
        drawioLoadTimer = setTimeout(() => {
          drawioLoadTimer = null;
          loadDrawioXmlNow(pendingDrawioXml);
        }, 200);
      };

      const flushDrawioLoadNow = () => {
        if (drawioLoadTimer) { clearTimeout(drawioLoadTimer); drawioLoadTimer = null; }
        if (pendingDrawioXml) loadDrawioXmlNow(pendingDrawioXml);
      };

      // 把本轮成果挂到对应 Agent 消息上：右侧对话里形成可回看的历史成果卡片
      const commitArtifact = (xml: string, nodes: number, edges: number) => {
        // 内核链路只接受服务端生成的完整 XML；旧链路才允许前端用增量节点兜底
        const artifactXml = xml || (!kernelEnabled && (
          accumulatedNodes.length + accumulatedEdges.length > 0
            ? `<mxGraphModel><root><mxCell id="0"/><mxCell id="1" parent="0"/>${accumulatedNodes.join('')}${accumulatedEdges.join('')}</root></mxGraphModel>`
            : ''
        ));
        if (!artifactXml) return;
        // 快照由后端在生成完成时权威落库（assetId 随 done 回传），前端不再二次落库，
        // 否则同一轮会出现两条历史记录
        setMessages(prev => prev.map(m => m.id === agentMsgId
          ? { ...m, drawIoXml: artifactXml, nodeCount: nodes, edgeCount: edges }
          : m));
      };

      // Clear the preview before starting a new stream
      if (currentSessionId === currentSessionRef.current) {
        setStreamingXml('');
      }
      setPreviewMessageId(null);
      setPreviewXml('');
      setPreviewAssetId(null);
      setHistoryOpen(false);
      // 新一轮开始：上一轮的 usage 不再代表「当前上下文」，清掉等本轮真实值
      setLiveUsage(null);

      // 后端会话失效时：重建会话并重发本轮消息（只重试一次）
      const recoverBackendSession = (reason: string) => {
        agentApi.createSession(selectedAgentId, ownerUserId || currentUser)
          .then((res) => {
            setSessionId(res.data.sessionId);
            setMessages(prev => prev.filter(m => m.id !== agentMsgId && m.id !== userMsg.id));
            setIsSending(false);
            setStreamPhase('');
            setStreamProgress('');
            void performSendMessage(displayContent, apiContent, true, res.data.sessionId, extra);
          })
          .catch(() => {
            // 重建也失败：保留本轮 Agent 气泡，把原因写进去（对话内红色告警行）
            setMessages(prev => prev.map(m => m.id === agentMsgId
              ? { ...m, error: `后端会话已失效且重建失败：${reason}` }
              : m));
            showNotice(`后端会话已失效且重建失败：${reason}`, 'error');
            setIsSending(false);
            setStreamPhase('');
            setStreamProgress('');
          });
      };

      const activeModelConfig = customModels.find(m => m.id === selectedCustomModelId && m.enabled);

      const streamRequest = {
        agentId: selectedAgentId,
        userId: ownerUserId || currentUser,
        sessionId: activeBackendSessionId,
        sessionKey: currentSessionId ? String(currentSessionId) : undefined,
        message: apiContent,
        attachments: extra?.attachments,
        customBaseUrl: activeModelConfig?.baseUrl || undefined,
        customApiKey: activeModelConfig?.apiKey || undefined,
        customCompletionsPath: activeModelConfig?.completionsPath || undefined,
        customModel: activeModelConfig?.model || undefined
      };

      const onStreamEvent = (event: StreamEvent) => {
          const { phase, chunk } = event;

          // Update phase display
          const phaseLabel: Record<string, string> = {
            answering: '💬 生成回答',
            analyzing: '🔍 分析需求',
            drawing: '🎨 绘制图表',
            reviewing: '✅ 检查优化',
            thinking: '🤔 思考中',
          };
          const currentPhaseLabel = phaseLabel[phase] || phaseLabel.thinking;

          if (phase !== 'done' && phase !== 'error' && phase !== 'usage' && phase !== 'session' && phase !== 'answering') {
            setStreamPhase(phase);
            updateStep(phase, currentPhaseLabel, '');
          }

          switch (chunk.type) {
            case 'drawio_node': {
              // 内核链路只消费服务端生成的完整 XML，不再前端拼装
              if (kernelEnabled) break;
              // If a previous agent (e.g. drawer) finished, and a new agent (e.g. reviewer) starts sending nodes,
              // we must reset the accumulators so we don't duplicate nodes.
              if (receivedDrawioDone) {
                // Because reviewer sends a FULL list of corrected nodes and edges,
                // we MUST clear the previous accumulated elements so they don't duplicate.
                accumulatedNodes = [];
                accumulatedEdges = [];
                nodeCount = 0;
                edgeCount = 0;
                receivedDrawioDone = false;
                // Preemptively clear the preview so we can cleanly redraw the reviewer's output
                if (currentSessionId === currentSessionRef.current) {
                  setStreamingXml('');
                }
              }

              hasIncrementalContent = true;
              nodeCount++;
              scheduleProgressUpdate(`添加节点 #${nodeCount}: ${chunk.label}`);

              // Sometimes AI returns empty XML or malformed tags, skip adding to prevent crashing draw.io
              if (chunk.xml && chunk.xml.trim() !== '' && chunk.xml.includes('<mxCell')) {
                  accumulatedNodes.push(chunk.xml);
              }

              // Incrementally load the accumulated cells into draw.io (throttled)
              const nodeLoadXml = `<mxGraphModel><root><mxCell id="0"/><mxCell id="1" parent="0"/>${accumulatedNodes.join('')}${accumulatedEdges.join('')}</root></mxGraphModel>`;
              scheduleDrawioLoad(nodeLoadXml);
              break;
            }

            case 'drawio_edge': {
              if (kernelEnabled) break;
              if (receivedDrawioDone) {
                accumulatedNodes = [];
                accumulatedEdges = [];
                nodeCount = 0;
                edgeCount = 0;
                receivedDrawioDone = false;
                if (currentSessionId === currentSessionRef.current) {
                  setStreamingXml('');
                }
              }

              hasIncrementalContent = true;
              edgeCount++;
              scheduleProgressUpdate(`添加连线 #${edgeCount}: ${chunk.label || chunk.source + '→' + chunk.target}`);

              if (chunk.xml && chunk.xml.trim() !== '' && chunk.xml.includes('<mxCell')) {
                  accumulatedEdges.push(chunk.xml);
              }

              // Incrementally load the accumulated cells into draw.io (throttled)
              const edgeLoadXml = `<mxGraphModel><root><mxCell id="0"/><mxCell id="1" parent="0"/>${accumulatedNodes.join('')}${accumulatedEdges.join('')}</root></mxGraphModel>`;
              scheduleDrawioLoad(edgeLoadXml);
              break;
            }

            case 'drawio_done': {
              hasIncrementalContent = true;
              receivedDrawioDone = true;
              finalXml = chunk.content;
              if (chunk.artifactId) {
                kernelArtifactId = chunk.artifactId;
                kernelArtifactVersion = chunk.version;
              }
              if (chunk.turnId) {
                const turnId = chunk.turnId;
                setMessages(prev => prev.map(m => m.id === agentMsgId ? { ...m, kernelTurnId: turnId } : m));
              }
              if (chunk.title) {
                const title = chunk.title;
                setMessages(prev => prev.map(m => m.id === agentMsgId ? { ...m, kernelTitle: title } : m));
                // 会话名如果还是「New Chat / 由首条 prompt 推导」的自动名，升级成模型标题
                setSessions(prev => prev.map(s => {
                  if (s.id !== currentSessionId) return s;
                  const firstUser = s.messages.find(m => m.role === 'user');
                  const autoTitle = firstUser ? toArtifactTitle(firstUser.content) : '';
                  if (!s.title || s.title === 'New Chat' || s.title === autoTitle) {
                    return { ...s, title };
                  }
                  return s;
                }));
              }
              if (typeof chunk.nodeCount === 'number') nodeCount = chunk.nodeCount;
              if (typeof chunk.edgeCount === 'number') edgeCount = chunk.edgeCount;
              setStreamProgress('🎨 绘制完成，正在加载最终图表...');

              // Only render the diagram and end the process if this is the final Reviewer output (or if there is no reviewer)
              // We identify the final output if phase is 'drawing' or 'done' (since we removed reviewer)
              const isFinalStage = phase === 'drawing' || phase === 'done';
              
              if (isFinalStage) {
                  // Final full load to ensure consistency (cancel any pending incremental load first)
                  if (finalXml && finalXml.trim() !== '') {
                    cancelDrawioLoad();
                    loadDrawioXmlNow(finalXml);
                  }

                  // Save final XML to session
                  setSessions(prev => prev.map(session => {
                    if (session.id === currentSessionId) {
                      return {
                        ...session,
                        drawIoXml: finalXml,
                        // 新一轮生成会取代之前的手动微调，清掉标记，避免导出里
                        // 永远多出一个过期的「手动微调」版本
                        manualEditedAt: undefined,
                        lastModified: Date.now()
                      };
                    }
                    return session;
                  }));

                  // 本轮成果挂到消息上：对话里保留每一轮结果，可点击卡片回看历史版本
                  commitArtifact(finalXml, nodeCount, edgeCount);
              }

              break;
            }

            case 'drawio': {
              // Legacy format: {"type":"drawio","content":"<xml>"}
              hasIncrementalContent = true;
              receivedDrawioDone = true;
              finalXml = chunk.content;

              const isFinalStage = phase === 'drawing' || phase === 'done';

              if (isFinalStage) {
                  if (finalXml && finalXml.trim() !== '') {
                    cancelDrawioLoad();
                    loadDrawioXmlNow(finalXml);
                  }

                  setSessions(prev => prev.map(session => {
                    if (session.id === currentSessionId) {
                      return {
                        ...session,
                        drawIoXml: finalXml,
                        manualEditedAt: undefined,
                        lastModified: Date.now()
                      };
                    }
                    return session;
                  }));

                  // 快照落库已由后端在生成完成时权威写入（platform_asset），前端不再双写
                  commitArtifact(finalXml, nodeCount, edgeCount);
              }

              break;
            }

            case 'user': {
              // AI returns a text response (not a diagram)
              if (chunk.content) {
                  // Sometimes the backend might leak raw JSON payload strings if the filter didn't catch it
                  let displayContent = chunk.content;
                  const trimmedContent = chunk.content.trim();
                  
                  // 后端可能把 {"type":"user"|"chat", "content":...} 作为文本回传；
                  // 这里统一取出 content，避免把原始 JSON 显示给用户。
                  if (trimmedContent.startsWith('{') && trimmedContent.includes('"content"')) {
                      try {
                          const parsed = JSON.parse(trimmedContent);
                          if (typeof parsed.content === 'string' && parsed.content) {
                              displayContent = parsed.content;
                          }
                      } catch {
                          // Try regex extraction if JSON parse fails due to streaming fragmentation
                          const match = trimmedContent.match(/"content"\s*:\s*"((?:\\.|[^"\\])*)"/);
                          if (match && match[1]) {
                              try {
                                  displayContent = JSON.parse(`"${match[1]}"`);
                              } catch {
                                  displayContent = match[1].replace(/\\n/g, '\n');
                              }
                          }
                      }
                  }

                  // Sequential agents (analyst -> generator -> reviewer) may each echo the same
                  // clarification JSON. The LAST one is the final output, so replace instead of append.
                  hasIncrementalContent = true;
                  agentTextContent = displayContent;

                  // Make sure we only append actual text to the chat bubble, and skip any raw XML artifacts
                  const isRawXmlLeak = displayContent.trim().startsWith('<mxCell') || displayContent.trim().startsWith('<mxGraphModel');

                  if (!isRawXmlLeak && accumulatedContent.trim() !== displayContent.trim()) {
                      accumulatedContent = displayContent;
                  }
                  
                  scheduleMessageUpdate();
              }
              break;
            }

            case 'status': {
              // Intermediate status message
              if (chunk.content) {
                 const text = chunk.content.trim();
                 // Filter out markdown code block syntax and raw JSON syntax from reasoning display
                 if (text !== '}' && text !== '{' && text !== ']' && text !== '[' && 
                     !text.startsWith('```') && 
                     !text.startsWith('"type":') &&
                     !text.startsWith('{"') &&
                     !text.startsWith('"id":') &&
                     !text.startsWith('"xml":') &&
                     !text.startsWith('<mxCell') &&
                     !text.startsWith('<mxGraphModel') &&
                     !text.includes('"drawio_node"') &&
                     !text.includes('"drawio_edge"') &&
                     !text.includes('"drawio_done"')) {
                     
                     // Don't append if the text is exactly the same as the last line to avoid repetitive status spam
                     if (!accumulatedReasoning.endsWith(text + '\n')) {
                         accumulatedReasoning += chunk.content + '\n';
                     }
                     updateStep(phase, currentPhaseLabel, chunk.content);
                     scheduleProgressUpdate(text.substring(0, 50) + '...');
                     scheduleMessageUpdate();
                 }
              }
              break;
            }

            case 'token': {
              // Real-time token output
              if (chunk.content) {
                  const text = chunk.content.trim();
                  // We can accumulate tokens into the current step to show dynamic progress
                  // To avoid huge XML rendering lag, we can filter out JSON syntax
                  if (text !== '}' && text !== '{' && text !== ']' && text !== '[' && 
                     !text.startsWith('```') && 
                     !text.startsWith('"type":') &&
                     !text.startsWith('{"') &&
                     !text.startsWith('"id":') &&
                     !text.startsWith('"xml":') &&
                     !text.startsWith('<mxCell') &&
                     !text.startsWith('<mxGraphModel') &&
                     !text.includes('"drawio_node"') &&
                     !text.includes('"drawio_edge"') &&
                     !text.includes('"drawio_done"')) {
                      
                      // Avoid repeating the exact same text token
                      const stepIndex = accumulatedSteps.findIndex(s => s.phase === phase);
                      if (stepIndex >= 0 && accumulatedSteps[stepIndex].content.endsWith(chunk.content)) {
                          // Skip duplicate token append
                      } else {
                          appendStepText(phase, currentPhaseLabel, chunk.content);
                          scheduleMessageUpdate();
                      }
                  }
              }
              break;
            }

            case 'thought': {
              // ADK 的原生思考内容（text.thought）：此前前端没有处理，导致「思考过程」
              // 只显示零散的状态/JSON 片段。这里单独聚合为「思考」步骤。
              if (chunk.content) {
                  accumulatedReasoning += chunk.content;
                  appendStepText('thinking', '💭 思考', chunk.content);
                  scheduleMessageUpdate();
              }
              break;
            }

            case 'usage': {
              // 真实 token 用量：一轮里多个 agent 各回一次，取单次最大值作为上下文占用。
              const promptTokens = chunk.promptTokens || 0;
              if (promptTokens > 0) {
                setLiveUsage(prev => {
                  const sameSession = prev && prev.sessionId === String(currentSessionId);
                  const prevMax = sameSession ? prev.promptTokens : 0;
                  if (promptTokens <= prevMax) return prev;
                  return {
                    sessionId: String(currentSessionId),
                    promptTokens,
                    candidatesTokens: chunk.candidatesTokens || 0,
                    totalTokens: chunk.totalTokens || 0,
                  };
                });
              }
              break;
            }

            case 'session': {
              // 后端重建了会话：同步权威 sessionId，后续请求不再带脏 id
              const authoritativeSessionId = chunk.content;
              if (authoritativeSessionId && authoritativeSessionId !== activeBackendSessionId) {
                activeBackendSessionId = authoritativeSessionId;
                setSessionId(authoritativeSessionId);
              }
              break;
            }

            case 'error': {
              sawStreamError = true;
              const errorText = chunk.content || '生成失败，请稍后重试。';
              // 运行期异常写进本轮 Agent 消息（对话内红色告警行），
              // 同时保留顶部 toast 作为即时提醒。
              streamErrorMessage = errorText;
              setMessages(prev => prev.map(m => m.id === agentMsgId ? { ...m, error: errorText } : m));
              showNotice(errorText, 'error');
              flushMessageNow();
              break;
            }

            case 'done': {
              // Stream completed explicitly by backend
              accumulatedSteps.forEach(s => { s.status = 'done'; });
              // 服务端已权威落库快照：这里只接收 id，避免前端再写一条造成重复历史
              if (typeof chunk.assetId === 'number') {
                const doneAssetId = chunk.assetId;
                setMessages(prev => prev.map(m => m.id === agentMsgId ? { ...m, assetId: doneAssetId } : m));
                setAssetVersion((v) => v + 1);
              }
              const doneArtifactId = chunk.artifactId || kernelArtifactId;
              if (doneArtifactId) {
                setMessages(prev => prev.map(m => m.id === agentMsgId
                  ? { ...m, kernelArtifactId: doneArtifactId, kernelVersion: chunk.version ?? kernelArtifactVersion }
                  : m));
                setAssetVersion((v) => v + 1);
              }
              flushDrawioLoadNow();
              if (nodeCount > 0 || receivedDrawioDone) {
                // 完成摘要以「成果卡片」形式展示在对话里，不再拼进正文
                commitArtifact(finalXml, nodeCount, edgeCount);
              } else if (!receivedDrawioDone && !agentTextContent && !hasIncrementalContent) {
                if (!noResponseNotified) {
                  noResponseNotified = true;
                  // 本轮确实没有产出：把原因写进对话（红色告警行），并保留 sessionId。
                  // 之前这里会 setSessionId('')，导致下一句被当成新会话、丢掉上下文记忆。
                  const reason = streamErrorMessage
                    || '本轮未收到模型的有效响应（可能被上游中断或返回为空）。会话上下文已保留，可以直接重试或继续追问。';
                  setMessages(prev => prev.map(m => m.id === agentMsgId ? { ...m, error: reason } : m));
                  showNotice('本轮未收到有效响应，详见对话中的告警。', 'error');
                }
              }
              flushMessageNow();
              setStreamPhase('done');
              break;
            }
          }
      };

      // onError
      const onStreamError = (error: Error) => {
          console.error('Stream error:', error);
          flushMessageNow();
          flushProgressNow();

          // 只有「明确证据」说明后端会话不存在时才重建会话（重建会丢失上下文记忆）。
          // 之前把「本轮还没产出内容」也当成会话失效，导致任何一次上游抖动 / 超时
          // 都会静默换一个新 session，下一句追问就完全失忆。
          const sessionMissing = /Session not found|session .*not found|会话.*不存在/i.test(error.message)
            || (sawStreamError && /session/i.test(streamErrorMessage));
          if (!kernelEnabled && !retried && sessionMissing) {
            recoverBackendSession(error.message);
            return;
          }
          
          // 把异常写进本轮 Agent 消息（对话内红色告警行），保留 sessionId。
          if (error.name !== 'AbortError') {
              const reason = streamErrorMessage || error.message || '连接异常，请稍后重试。';
              setMessages(prev => prev.map(m => m.id === agentMsgId
                ? { ...m, error: reason, steps: m.steps?.map(s => ({ ...s, status: 'done' as const })) }
                : m));
              if (!streamErrorMessage) {
                showNotice(`连接异常：${error.message}`, 'error');
              }
          } else {
              // 用户主动中止：只收尾步骤状态，不当作错误
              setMessages(prev => prev.map(m => m.id === agentMsgId ? { ...m, steps: m.steps?.map(s => ({...s, status: 'done'})) } : m));
          }
          
          setIsSending(false);
          setStreamPhase('');
          setStreamProgress('');
      };

      // onComplete
      const onStreamComplete = () => {
          // 流正常结束但中间回过 error chunk 且没有任何产出：只有明确是「会话不存在」
          // 才重建会话；其他异常直接在当前会话里重试即可，重建会丢上下文记忆。
          if (!kernelEnabled && !retried && sawStreamError && !hasIncrementalContent && nodeCount === 0
              && /session/i.test(streamErrorMessage) && /not found|不存在/i.test(streamErrorMessage)) {
            recoverBackendSession(streamErrorMessage);
            return;
          }
          flushMessageNow();
          flushProgressNow();
          flushDrawioLoadNow();
          // 本轮已落库到会话；清掉流式 XML，避免历史版本预览被 streamingXml 覆盖
          if (currentSessionId === currentSessionRef.current) {
            setStreamingXml('');
          }
          setIsSending(false);
          setStreamPhase('');
          setStreamProgress('');
          
          // Fallback if drawio_done wasn't explicitly sent
          if (!receivedDrawioDone && nodeCount > 0) {
              commitArtifact(finalXml, nodeCount, edgeCount);
              setMessages(prev => prev.map(m => (
                  m.id === agentMsgId
                      ? { ...m, steps: m.steps?.map(s => ({ ...s, status: 'done' as const })) }
                      : m
              )));
          } else if (!receivedDrawioDone && !agentTextContent && !hasIncrementalContent) {
              if (!noResponseNotified) {
                  noResponseNotified = true;
                  // 同 done 分支：把原因写进对话，保留 sessionId，避免丢上下文记忆
                  const reason = streamErrorMessage
                      || '本轮未收到模型的有效响应（可能被上游中断或返回为空）。会话上下文已保留，可以直接重试或继续追问。';
                  showNotice('本轮未收到有效响应，详见对话中的告警。', 'error');
                  setMessages(prev => prev.map(m => (
                      m.id === agentMsgId
                          ? { ...m, error: reason, steps: m.steps?.map(s => ({ ...s, status: 'done' as const })) }
                          : m
                  )));
              }
          } else {
              setMessages(prev => prev.map(m => {
                  if (m.id === agentMsgId) {
                      return { ...m, steps: m.steps?.map(s => ({...s, status: 'done'})) };
                  }
                  return m;
              }));
          }
      };

      const controller = kernelEnabled
        ? runStream.start(
            {
              agentId: selectedAgentId,
              sessionKey: currentSessionId ? String(currentSessionId) : '',
              message: apiContent,
              attachments: extra?.attachments,
              customBaseUrl: activeModelConfig?.baseUrl || undefined,
              customApiKey: activeModelConfig?.apiKey || undefined,
              customCompletionsPath: activeModelConfig?.completionsPath || undefined,
              customModel: activeModelConfig?.model || undefined,
            },
            { onEvent: onStreamEvent, onError: onStreamError, onComplete: onStreamComplete }
          )
        : await agentApi.chatStream(streamRequest, onStreamEvent, onStreamError, onStreamComplete);

      streamAbortRef.current = controller;

    } catch (error) {
      console.error('Chat error:', error);
      const reason = error instanceof Error ? error.message : '发送失败，请重试。';
      // 发送前的失败同样写进本轮 Agent 消息（对话内红色告警行）
      setMessages(prev => prev.map(m => m.id === agentMsgId ? { ...m, error: reason } : m));
      showNotice(reason, 'error');
      setIsSending(false);
      setStreamPhase('');
      setStreamProgress('');
      setStreamingXml('');
    }
  };

  // ===== 上下文引用（画布 / 文本片段 / 附件） =====
  const addCanvasContextRef = () => {
    if (!currentXml) return;
    // 在添加时就锁定那一版 XML：之后用户切换预览版本，引用内容也不应跟着变
    const xml = currentXml;
    setContextRefs((prev) => {
      if (prev.some((ref) => ref.kind === 'canvas')) return prev;
      return [...prev, { id: genId(), kind: 'canvas', label: canvasContextLabel, xml }];
    });
  };

  const addTextContextRef = (content: string, label?: string) => {
    const text = content.trim();
    if (!text) return;
    const trimmed = text.length > CONTEXT_REF_MAX_CHARS ? text.slice(0, CONTEXT_REF_MAX_CHARS) : text;
    setContextRefs((prev) => [...prev, {
      id: genId(),
      kind: 'text',
      label: label || (trimmed.length > 24 ? `${trimmed.slice(0, 24)}…` : trimmed),
      content: trimmed,
    }]);
  };

  /** 读取文件为 base64（不含 data: 前缀） */
  const readFileAsBase64 = (file: File): Promise<string> =>
    new Promise((resolve, reject) => {
      const reader = new FileReader();
      reader.onload = () => {
        const result = typeof reader.result === 'string' ? reader.result : '';
        const comma = result.indexOf(',');
        resolve(comma >= 0 ? result.slice(comma + 1) : result);
      };
      reader.onerror = () => reject(reader.error || new Error('read failed'));
      reader.readAsDataURL(file);
    });

  /**
   * 生成缩略图 data url。
   *
   * <p>原图会随请求整包发给模型，但不能整包存进 localStorage / messagesJson
   * （一张手机照片就超配额）。回显只用缩略图，原图仅在内存里保留到发送完成。</p>
   */
  const makeThumbnail = (file: File): Promise<string> =>
    new Promise((resolve) => {
      const objectUrl = URL.createObjectURL(file);
      const img = new Image();
      img.onload = () => {
        try {
          const maxSide = 320;
          const scale = Math.min(1, maxSide / Math.max(img.width, img.height));
          const width = Math.max(1, Math.round(img.width * scale));
          const height = Math.max(1, Math.round(img.height * scale));
          const canvas = document.createElement('canvas');
          canvas.width = width;
          canvas.height = height;
          const ctx = canvas.getContext('2d');
          if (!ctx) {
            resolve(objectUrl);
            return;
          }
          ctx.drawImage(img, 0, 0, width, height);
          resolve(canvas.toDataURL('image/jpeg', 0.72));
        } catch {
          resolve(objectUrl);
        } finally {
          URL.revokeObjectURL(objectUrl);
        }
      };
      img.onerror = () => {
        URL.revokeObjectURL(objectUrl);
        resolve('');
      };
      img.src = objectUrl;
    });

  const handleContextFiles = async (files: FileList | null) => {
    if (!files || files.length === 0) return;
    const next: ContextRef[] = [];
    for (const file of Array.from(files)) {
      // 图片走多模态：整包 base64 交给模型，不做文本解码
      if (file.type.startsWith('image/')) {
        if (file.size > CONTEXT_IMAGE_MAX_BYTES) {
          showNotice(`「${file.name}」超过 4MB，已跳过`, 'error');
          continue;
        }
        try {
          const dataBase64 = await readFileAsBase64(file);
          if (!dataBase64) {
            showNotice(`「${file.name}」读取失败`, 'error');
            continue;
          }
          next.push({
            id: genId(),
            kind: 'image',
            label: file.name,
            mimeType: file.type || 'image/png',
            dataBase64,
            previewUrl: await makeThumbnail(file),
          });
        } catch {
          showNotice(`「${file.name}」读取失败`, 'error');
        }
        continue;
      }
      // 其余按文本处理
      if (file.size > CONTEXT_FILE_MAX_BYTES) {
        showNotice(`「${file.name}」超过 256KB，已跳过`, 'error');
        continue;
      }
      try {
        const text = await file.text();
        if (!text.trim()) {
          showNotice(`「${file.name}」没有可读取的文本内容`, 'info');
          continue;
        }
        const trimmed = text.length > CONTEXT_REF_MAX_CHARS ? text.slice(0, CONTEXT_REF_MAX_CHARS) : text;
        next.push({ id: genId(), kind: 'file', label: file.name, content: trimmed });
      } catch {
        showNotice(`「${file.name}」读取失败`, 'error');
      }
    }
    if (next.length > 0) setContextRefs((prev) => [...prev, ...next]);
  };

  const removeContextRef = (id: string) => {
    setContextRefs((prev) => prev.filter((ref) => ref.id !== id));
  };

  /** 引用某个历史成果作为画布上下文（点卡片悬浮按钮时用） */
  const addCanvasContextRefFor = (label: string, xml: string) => {
    if (!xml) return;
    setContextRefs((prev) => {
      if (prev.some((ref) => ref.kind === 'canvas')) return prev;
      return [...prev, { id: genId(), kind: 'canvas', label, xml }];
    });
  };

  /** 把引用拼成一段结构化上下文，附在用户要求之前 */
  const buildContextBlock = (refs: ContextRef[]): string => {
    if (refs.length === 0) return '';
    const blocks: string[] = [];
    const canvasRef = refs.find((ref) => ref.kind === 'canvas');
    if (canvasRef) {
      // 优先用引用里携带的那一版 XML（可能是历史版本），否则退回当前画布
      const xml = canvasRef.xml || currentXml;
      if (xml) {
        blocks.push([
          `[参考画布] 用户希望基于「${canvasRef.label}」这张已经生成的图表进行修改。`,
          '请保留用户没有要求变更的节点和连线，只输出修改后的新语义图。',
          '```xml',
          xml,
          '```',
        ].join('\n'));
      }
    }
    // 图片是多模态附件，走请求的 attachments 字段，不塞进文本上下文
    refs.filter((ref) => ref.kind !== 'canvas' && ref.kind !== 'image').forEach((ref) => {
      if (ref.kind !== 'file' && ref.kind !== 'text') return;
      const tag = ref.kind === 'file' ? '参考附件' : '参考文本';
      blocks.push([
        `[${tag}] ${ref.label}`,
        '```',
        ref.content,
        '```',
      ].join('\n'));
    });
    return blocks.join('\n\n');
  };

  /** 引用 → 内核附件（只取图片） */
  const buildKernelAttachments = (refs: ContextRef[]) =>
    refs
      .filter((ref): ref is Extract<ContextRef, { kind: 'image' }> => ref.kind === 'image')
      .map((ref) => ({ name: ref.label, mimeType: ref.mimeType, dataBase64: ref.dataBase64 }));

  /** 引用 → 用户消息展示附件 */
  const buildMessageAttachments = (refs: ContextRef[]): MessageAttachment[] =>
    refs
      .filter((ref) => ref.kind === 'image' || ref.kind === 'file')
      .map((ref) => ref.kind === 'image'
        ? { name: ref.label, mimeType: ref.mimeType, previewUrl: ref.previewUrl }
        : { name: ref.label, mimeType: 'text/plain', text: ref.content.slice(0, 200) });

  /** 引用 → 用户消息展示引用卡片（不含附件，附件单独渲染） */
  const buildMessageReferences = (refs: ContextRef[]): MessageReference[] =>
    refs
      .filter((ref) => ref.kind === 'canvas' || ref.kind === 'text')
      .map((ref) => ref.kind === 'canvas'
        ? { kind: 'canvas' as const, label: ref.label }
        : { kind: 'text' as const, label: ref.label, snippet: ref.content.slice(0, 160) });

  const handleSendMessage = async () => {
    // 允许「只带附件/引用、不写文字」发送（多模态场景很常见）
    const hasRefs = contextRefs.length > 0;
    if ((!inputValue.trim() && !hasRefs) || isSending || !currentSessionId) return;

    const content = inputValue;
    setInputValue('');
    const textarea = document.querySelector('textarea');
    if (textarea) textarea.style.height = '62px';

    setIsSending(true);

    // 引用「当前正在预览的版本」：用户点开历史成果卡片后再提问时，
    // 修改的是那一版，而不是会话里最新的一版。
    // 同时支持把文本片段 / 附件一起带进这一轮请求（opencode 风格）。
    const refs = contextRefs;
    setContextRefs([]);
    setShowContextMenu(false);
    setSelectionQuote(null);

    const contextBlock = buildContextBlock(refs);
    // 只带附件/引用没写文字时，给模型一个最小指令，避免后端因空输入拒绝
    const effectiveContent = content.trim() || '请参考以下内容处理。';
    const apiContent = contextBlock
      ? [contextBlock, '[用户要求]', effectiveContent].join('\n\n')
      : effectiveContent;
    // 图片走多模态附件，文本附件已在 contextBlock 里拼好
    performSendMessage(content.trim(), apiContent, false, undefined, {
      attachments: buildKernelAttachments(refs),
      displayAttachments: buildMessageAttachments(refs),
      references: buildMessageReferences(refs),
    });
  };

  const handleKeyDown = (e: React.KeyboardEvent) => {
    if (e.key === 'Enter' && !e.shiftKey) {
      e.preventDefault();
      handleSendMessage();
    }
  };

  const quickActions = [
    { label: 'UML类图', text: '请帮我绘制一个电商系统的UML类图，包含用户、订单、商品等类。' },
    { label: '时序图', text: '请帮我绘制一个用户登录注册的时序图，包含客户端、网关、认证服务、数据库。' },
    { label: '架构图', text: '请帮我绘制一个微服务系统架构图，包含接入层、业务逻辑层和数据层。' },
    { label: '业务流程图', text: '请帮我绘制一个电商购物流程图，包含商品浏览、加入购物车、下单、支付、发货等环节。' }
  ];

  const currentSession = sessions.find((s) => String(s.id) === String(currentSessionId));
  const currentGroup = groups.find((group) => group.id === currentGroupId);
  // 画布展示优先级：用户点选的历史成果 > 流式生成中 > 会话最新成果
  const currentXml = previewXml || streamingXml || currentSession?.drawIoXml || '';

  // 拉取当前会话的服务端历史快照：旧 platform_asset + P3 内核 artifact
  useEffect(() => {
    if (!ownerUserId || !currentSessionId) {
      setAssetHistory([]);
      return;
    }
    let cancelled = false;
    const sessionKey = String(currentSessionId);
    const conversationId = kernelApi.peekConversation(sessionKey);
    const kernelPromise = conversationId ? kernelApi.listArtifacts(conversationId) : Promise.resolve([]);
    const metricsPromise = conversationId ? kernelApi.listConversationMetrics(conversationId) : Promise.resolve([]);
    Promise.all([platformApi.assetList(ownerUserId, sessionKey), kernelPromise, metricsPromise])
      .then(([platformList, kernelList, metricsList]) => {
        if (cancelled) return;
        // 历史数据里可能有「前端 + 后端双写」留下的重复行：按内容去重，保留最新一条
        const seenContent = new Set<string>();
        const platformAssets: PlatformAssetDTO[] = platformList
          .filter((asset) => {
            if (seenContent.has(asset.content)) return false;
            seenContent.add(asset.content);
            return true;
          })
          .map((asset) => ({ ...asset, source: 'platform' as const }));
        const kernelAssets: PlatformAssetDTO[] = kernelList
          .filter((artifact) => artifact.type === 'drawio_xml')
          .map((artifact) => ({
            id: artifact.id,
            agentType: 'drawio',
            assetType: artifact.type,
            summary: artifact.summary || `DrawIO 图 · v${artifact.version}`,
            title: artifact.title,
            // 列表只拉元数据；预览时再按需拉 content
            content: '',
            createdAt: artifact.createdAt,
            source: 'kernel' as const,
            version: artifact.version,
            turnId: artifact.turnId,
          }));
        setAssetHistory([...platformAssets, ...kernelAssets].sort((a, b) => b.createdAt - a.createdAt));
        const nextMetrics: Record<string, import('@/api/kernel').KernelRunMetrics> = {};
        for (const metric of metricsList) {
          if (metric.turnId) nextMetrics[metric.turnId] = metric;
        }
        setMetricsByTurn(nextMetrics);
      })
      .catch(() => {
        if (!cancelled) setAssetHistory([]);
      });
    return () => { cancelled = true; };
    // assetVersion 在每轮成果落库后自增，用于刷新历史列表
  }, [ownerUserId, currentSessionId, assetVersion]);

  // 刷新 / 重进页面：若该会话有仍在执行的内核 run，则续传并恢复画布
  useEffect(() => {
    if (!currentSessionId || !kernelApi.isDrawioKernelEnabled()) return;
    if (isSendingRef.current) return;
    const sessionKey = String(currentSessionId);
    if (resumeCheckedRef.current === sessionKey) return;
    if (!kernelApi.peekConversation(sessionKey)) return;
    resumeCheckedRef.current = sessionKey;

    void runStream.resume(sessionKey, {
      onEvent: (event) => {
        if (resumeCheckedRef.current !== sessionKey) return;
        if (event.chunk.type === 'drawio_done') {
          const xml = event.chunk.content;
          setStreamingXml(xml);
          setSessions((prev) => prev.map((item) => item.id === currentSessionId
            ? { ...item, drawIoXml: xml, manualEditedAt: undefined, lastModified: Date.now() }
            : item));
        }
      },
      onError: () => {
        if (resumeCheckedRef.current !== sessionKey) return;
        setIsSending(false);
        setStreamPhase('');
        setStreamProgress('');
      },
      onComplete: () => {
        if (resumeCheckedRef.current !== sessionKey) return;
        // 续传结束：成果已写入会话，清掉流式 XML，避免覆盖历史版本预览
        setStreamingXml('');
        setIsSending(false);
        setStreamPhase('');
        setStreamProgress('');
        setAssetVersion((v) => v + 1);
      },
    }).then((controller) => {
      if (controller && resumeCheckedRef.current === sessionKey) {
        setIsSending(true);
        setStreamPhase('drawing');
        setStreamProgress('检测到未完成的运行，正在续传...');
      }
    });
    // runStream 是稳定的 useCallback；currentSessionId 变化时才需要重新检查
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [currentSessionId]);

  /**
   * 从成果卡片引用某一版作为画布上下文。
   * XML 可能只在服务端（刷新后内存已被剥离），这里按需解析后入引用。
   */
  const referenceArtifact = async (message: Message, label: string) => {
    let xml = message.drawIoXml || '';
    if (!xml && message.kernelArtifactId) {
      const cached = assetHistory.find((a) => String(a.id) === String(message.kernelArtifactId));
      xml = cached?.content || (await kernelApi.getArtifactContent(message.kernelArtifactId).catch(() => '')) || '';
    }
    if (!xml && message.assetId) {
      const cached = assetHistory.find((a) => String(a.id) === String(message.assetId));
      xml = cached?.content || '';
      if (!xml && ownerUserId && currentSessionId) {
        const list = await platformApi.assetList(ownerUserId, String(currentSessionId)).catch(() => []);
        xml = list.find((a) => a.id === message.assetId)?.content || '';
      }
    }
    if (!xml) {
      showNotice('这一版图表内容暂时读取不到，请稍后重试', 'error');
      return;
    }
    addCanvasContextRefFor(label, xml);
    showNotice('已加入本轮引用', 'info');
  };

  /** 预览某一轮的历史成果：优先用内存 XML，其次按需拉服务端内容 */
  const previewArtifact = (message: Message) => {
    if (message.drawIoXml) {
      setPreviewMessageId(message.id);
      setPreviewXml(message.drawIoXml);
      setPreviewAssetId(message.assetId ?? message.kernelArtifactId ?? null);
      return;
    }
    if (message.kernelArtifactId) {
      setPreviewMessageId(message.id);
      setPreviewAssetId(message.kernelArtifactId);
      const cachedKernel = assetHistory.find((a) => a.id === message.kernelArtifactId);
      if (cachedKernel?.content) {
        setPreviewXml(cachedKernel.content);
        return;
      }
      setPreviewXml('');
      void kernelApi.getArtifactContent(message.kernelArtifactId).then((xml) => {
        if (xml) setPreviewXml(xml);
      });
      return;
    }
    if (!message.assetId || !ownerUserId || !currentSessionId) return;
    const cached = assetHistory.find((a) => a.id === message.assetId);
    if (cached) {
      setPreviewMessageId(message.id);
      setPreviewXml(cached.content);
      setPreviewAssetId(cached.id);
      return;
    }
    // 历史列表还没拉到（如刚打开会话）：按需拉取后再预览
    platformApi.assetList(ownerUserId, String(currentSessionId)).then((list) => {
      const asset = list.find((a) => a.id === message.assetId);
      if (!asset) return;
      setAssetHistory(list);
      setPreviewMessageId(message.id);
      setPreviewXml(asset.content);
      setPreviewAssetId(asset.id);
    }).catch(() => {});
  };

  const previewServerAsset = (asset: PlatformAssetDTO) => {
    setPreviewMessageId(null);
    setPreviewAssetId(asset.id);
    setHistoryOpen(false);
    if (asset.source === 'kernel') {
      setPreviewXml('');
      void kernelApi.getArtifactContent(String(asset.id)).then((xml) => {
        if (xml) setPreviewXml(xml);
      });
      return;
    }
    setPreviewXml(asset.content);
  };

  /**
   * 成果卡片 / 历史记录共用的标题。
   *
   * <p>优先级：模型标题 > 本轮用户指令 > 上一版标题 > 会话名。
   * 但「流程图 / 图表 / 会话名」这类通用标题会让两轮不同的图同名，
   * 因此当最终标题过于笼统时，退化为「内容指纹（节点标签）」，
   * 保证两份不同流程图能被区分开。</p>
   */
  const artifactTitleFor = (message: Message, index?: number): string => {
    const genericTitles = new Set(['图表', '流程图', '图', 'New Chat', '历史版本', '当前画布']);
    const isGeneric = (title: string) => {
      const trimmed = title.trim();
      return !trimmed || genericTitles.has(trimmed) || trimmed === (currentSession?.title || '').trim();
    };

    let resolved = '';
    if (message.kernelTitle?.trim()) {
      resolved = message.kernelTitle.trim();
    } else {
      const anchor = typeof index === 'number' ? index : messages.findIndex((m) => m.id === message.id);
      // 修改轮的用户指令（「再加一个结束节点」）不适合做标题：优先复用上一版成果标题
      let fallbackTitle = '';
      if (anchor >= 0) {
        for (let i = anchor - 1; i >= 0; i -= 1) {
          const prev = messages[i];
          if (prev.role === 'agent' && prev.kernelTitle?.trim()) {
            fallbackTitle = prev.kernelTitle.trim();
            break;
          }
          if (prev.role === 'user' && prev.content.trim()) {
            const derived = toArtifactTitle(prev.content);
            if (derived) { resolved = derived; break; }
          }
        }
      }
      if (!resolved) resolved = fallbackTitle || currentSession?.title || '图表';
    }

    // 标题过于笼统时用内容指纹补足，避免多份不同流程图同名
    if (isGeneric(resolved)) {
      const hint = xmlContentHint(message.drawIoXml);
      if (hint) return hint;
    }
    return resolved;
  };

  /** 历史记录名：优先产物自带标题，其次按 turnId / asset 引用关联回对话 */
  const historyLabel = (asset: PlatformAssetDTO): string => {
    if (asset.title?.trim()) return asset.title.trim();
    if (asset.turnId) {
      const byTurn = messages.findIndex((m) => m.role === 'agent' && m.kernelTurnId === asset.turnId);
      if (byTurn >= 0) return artifactTitleFor(messages[byTurn], byTurn);
    }
    const byRef = messages.findIndex((m) => m.role === 'agent'
      && (m.assetId === asset.id || m.kernelArtifactId === asset.id));
    if (byRef >= 0) return artifactTitleFor(messages[byRef], byRef);

    // 老数据没有引用：用时间就近匹配那一轮，避免历史标题全都退化成会话名
    let anchorIndex = -1;
    for (let i = messages.length - 1; i >= 0; i -= 1) {
      if (messages[i].timestamp <= asset.createdAt) {
        anchorIndex = i + 1;
        break;
      }
    }
    if (anchorIndex >= 0) {
      for (let i = anchorIndex - 1; i >= 0; i -= 1) {
        const msg = messages[i];
        if (msg.role !== 'user') continue;
        const text = toArtifactTitle(msg.content, 22);
        if (!text) continue;
        return text;
      }
    }
    return currentSession?.title || '历史版本';
  };

  const backToLatest = () => {
    setPreviewMessageId(null);
    setPreviewXml('');
    setPreviewAssetId(null);
  };

  const drawAgents = agents.filter((agent) =>
    agent.agentName?.toLowerCase().includes('draw') || agent.agentDesc?.toLowerCase().includes('draw')
  );
  const availableAgents = drawAgents.length > 0 ? drawAgents : agents;
  const selectedAgent = availableAgents.find((agent) => agent.agentId === selectedAgentId) || availableAgents[0];

  const keyword = sessionSearch.trim().toLowerCase();
  const visibleGroups = groups.map((group) => ({
    ...group,
    sessions: sessions
      .filter((session) => session.groupId === group.id)
      .filter((session) => !keyword || session.title.toLowerCase().includes(keyword))
      .sort((a, b) => b.lastModified - a.lastModified),
  }));

  const exportFormatMeta = {
    png: { label: 'PNG 图片', ext: '.png', desc: '高清位图，适合文档与演示' },
    drawio: { label: 'Draw.io', ext: '.drawio', desc: '可继续编辑的源文件' },
    svg: { label: 'SVG 矢量', ext: '.svg', desc: '无损缩放，适合排版' },
  } as const;

  // 会话里每一轮生成的图表都可以作为导出目标（最新的排在最前）
  const exportOptions = useMemo<ExportOption[]>(() => {
    const options: ExportOption[] = [];
    // 历史数据里可能有「前端 + 后端双写」留下的重复成果：按产物引用去重，保留最新一条
    const seen = new Set<string>();
    messages.forEach((msg, index) => {
      if (msg.role !== 'agent') return;
      if (!msg.drawIoXml && !msg.assetId && !msg.kernelArtifactId) return;
      const dedupeKey = msg.kernelArtifactId
        ? `kernel:${msg.kernelArtifactId}`
        : msg.assetId
          ? `asset:${msg.assetId}`
          : msg.drawIoXml
            ? `xml:${msg.drawIoXml}`
            : '';
      if (dedupeKey) {
        if (seen.has(dedupeKey)) return;
        seen.add(dedupeKey);
      }
      const label = artifactTitleFor(msg, index);
      const detailParts: string[] = [];
      if (msg.kernelVersion) detailParts.push(`v${msg.kernelVersion}`);
      if (typeof msg.nodeCount === 'number') detailParts.push(`${msg.nodeCount} 节点 · ${msg.edgeCount ?? 0} 连线`);
      detailParts.push('Draw.io');
      const hint = xmlContentHint(msg.drawIoXml);
      if (hint) detailParts.push(hint);
      options.push({
        key: msg.id,
        label,
        detail: detailParts.join(' · '),
        xml: msg.drawIoXml,
        assetId: msg.assetId,
        kernelArtifactId: msg.kernelArtifactId,
        createdAt: msg.timestamp,
        format: 'drawio',
      });
    });

    // 用户手动微调过画布：微调后的版本独立于任何一轮对话产物，必须单独可选，
    // 否则「调出导出却还是最初生成的样子」。仅当它和最新一轮产物确实不同才加入，
    // 避免没改过时出现两个一模一样的版本。
    const manualEditedAt = currentSession?.manualEditedAt;
    const manualXml = currentSession?.drawIoXml;
    const latestOption = options[options.length - 1];
    const manualDiffers = !!manualEditedAt && !!manualXml
      && manualXml !== (latestOption?.xml || '');
    if (manualDiffers) {
      const hint = xmlContentHint(manualXml);
      options.push({
        key: 'manual-canvas',
        label: `${currentSession?.title || '当前画布'}（手动微调）`,
        detail: ['手动微调', 'Draw.io', hint].filter(Boolean).join(' · '),
        xml: manualXml,
        createdAt: manualEditedAt,
        format: 'drawio',
      });
    }

    // 同名版本消歧：两轮对话都是「流程图」时，标题会完全一样，用户无法区分。
    // 这里统计重复标题，给重复的版本统一追加「vN · 时间」，并让 detail 带上内容指纹。
    const labelCount = new Map<string, number>();
    options.forEach((option) => {
      labelCount.set(option.label, (labelCount.get(option.label) || 0) + 1);
    });
    let versionCounter = 0;
    options.forEach((option) => {
      versionCounter += 1;
      const duplicated = (labelCount.get(option.label) || 0) > 1;
      if (duplicated) {
        const time = formatVersionTime(option.createdAt);
        const suffix = [`v${versionCounter}`, time].filter(Boolean).join(' · ');
        option.label = `${option.label} · ${suffix}`;
      }
    });

    options.reverse();
    // 对话里没有任何成果、也没有手动微调时（老数据），把当前画布补成唯一导出目标
    if (options.length === 0 && currentSession?.drawIoXml) {
      options.push({
        key: 'current-canvas',
        label: currentSession.title || '当前图表',
        detail: '当前画布 · Draw.io',
        xml: currentSession.drawIoXml,
        createdAt: currentSession.lastModified,
        format: 'drawio',
      });
    }
    return options;
  }, [messages, currentSession?.drawIoXml, currentSession?.title, currentSession?.manualEditedAt, currentSession?.lastModified]);

  /** 按需把某个导出目标解析成 XML（历史版本可能只存了引用） */
  const resolveExportXml = async (option: ExportOption | undefined): Promise<string> => {
    if (!option) return currentSession?.drawIoXml || '';
    if (option.xml) return option.xml;
    if (option.key === 'manual-canvas' || option.key === 'current-canvas') {
      return currentSession?.drawIoXml || '';
    }
    if (option.kernelArtifactId) {
      const cached = assetHistory.find((asset) => asset.id === option.kernelArtifactId);
      if (cached?.content) return cached.content;
      return (await kernelApi.getArtifactContent(option.kernelArtifactId)) || '';
    }
    if (option.assetId) {
      const cached = assetHistory.find((asset) => asset.id === option.assetId);
      if (cached?.content) return cached.content;
      if (ownerUserId && currentSessionId) {
        const list = await platformApi.assetList(ownerUserId, String(currentSessionId));
        const asset = list.find((item) => item.id === option.assetId);
        if (asset?.content) return asset.content;
      }
    }
    return '';
  };

  const selectExportTarget = async (key: string) => {
    setExportTargetKey(key);
    setExportError('');
    setExportBaseSize(null);
    const option = exportOptions.find((item) => item.key === key);
    setExportTargetLoading(true);
    try {
      const xml = await resolveExportXml(option);
      setExportTargetXml(xml);
      if (!xml) setExportError('该版本暂时无法读取，请稍后重试或选择其他版本');
    } catch (error) {
      setExportTargetXml('');
      setExportError(error instanceof Error ? error.message : '读取图表失败');
    } finally {
      setExportTargetLoading(false);
    }
  };

  // 预览渲染完成后测量 1x 尺寸；切换 2x/3x 时直接乘倍数展示真实输出分辨率
  useEffect(() => {
    if (!showExportModal || !exportTargetXml || exportTargetLoading) {
      setExportBaseSize(null);
      return;
    }
    const measure = () => {
      const size = exportViewerRef.current?.getSize() || null;
      if (size) setExportBaseSize(size);
    };
    // viewer 是异步渲染的：脚本加载 + 布局可能超过 350ms，多测一次保证尺寸能出来
    const timers = [400, 1200].map((delay) => window.setTimeout(measure, delay));
    return () => timers.forEach((timer) => window.clearTimeout(timer));
  }, [showExportModal, exportTargetXml, exportTargetLoading, exportScale, exportBackground, exportFormat]);

  const openEditor = () => {
    if (!currentXml) return;
    setEditorXml(currentXml);
    editorDraftXmlRef.current = currentXml;
    setShowXmlPreview(false);
    setIsEditorOpen(true);
  };

  const commitEditorXml = (xml: string) => {
    if (!xml.trim() || !currentSessionId) return;
    // 手动微调是「当前画布」的一次独立修改，不属于任何一轮对话产物。
    // 记下时间戳，导出/历史里要能把它作为一个独立版本呈现（否则用户微调后
    // 调出导出，看到的还是最初生成的那一版）。
    const editedAt = Date.now();
    setSessions((prev) => prev.map((session) => (
      session.id === currentSessionId
        ? { ...session, drawIoXml: xml, lastModified: editedAt, manualEditedAt: editedAt }
        : session
    )));
    // 清掉历史预览：手动编辑后画布展示的必须是刚保存的版本，
    // 而不是 previewXml 里那份旧的、优先级更高的历史 XML。
    setPreviewMessageId(null);
    setPreviewXml('');
    setPreviewAssetId(null);
    setStreamingXml('');
    setIsEditorOpen(false);
    showNotice('已保存手动微调，导出与画布将使用最新版本。', 'success');
  };

  const handleSaveEditor = () => {
    commitEditorXml(editorDraftXmlRef.current || editorXml);
  };

  const openExportModal = () => {
    setExportFileName(currentSession?.title || 'diagram');
    setExportError('');
    setExportPreviewZoom(1);
    setExportPreviewExpanded(false);
    setShowExportModal(true);
    // 默认导出「用户正在看的版本」：
    // 1) 点了历史成果卡片 → 导出那一版；
    // 2) 否则若刚手动微调过（manual-canvas 排在最前）→ 导出微调后的版本；
    // 3) 再否则导出最新一轮。
    const preferred = exportOptions.find((option) => option.key === previewMessageId)
      || exportOptions[0];
    if (preferred) {
      void selectExportTarget(preferred.key);
    } else {
      setExportTargetKey('');
      setExportTargetXml(currentSession?.drawIoXml || '');
    }
  };

  const handleExport = async () => {
    setIsExporting(true);
    setExportError('');
    try {
      const xml = exportTargetXml || currentSession?.drawIoXml || '';
      if (!xml) throw new Error('当前会话还没有可导出的图表');
      const baseName = (exportFileName.trim() || currentSession?.title || 'diagram').replace(/[\\/:*?"<>|]/g, '_');
      // 文件名带版本时间：多份不同流程图导出后不会互相覆盖、也便于区分
      const stamp = selectedExportOption?.createdAt
        ? `-${new Date(selectedExportOption.createdAt).toISOString().slice(5, 16).replace('T', '-').replace(':', '')}`
        : '';

      if (exportFormat === 'drawio') {
        downloadBlob(new Blob([xml], { type: 'application/xml;charset=utf-8' }), `${baseName}${stamp}.drawio`);
      } else {
        // 用导出预览自己的 SVG，确保导出的是「选中的版本」而不是背后画布上的版本。
        // PNG 直接按目标倍率生成矢量尺寸，保证 2x/3x/4x 的文字和线条都是原生清晰度。
        const svg = exportViewerRef.current?.getSvg(exportFormat === 'png' ? exportScale : 1);
        if (!svg) throw new Error('导出预览尚未渲染完成，请稍后再试');
        if (exportFormat === 'svg') {
          downloadBlob(new Blob([svg], { type: 'image/svg+xml;charset=utf-8' }), `${baseName}${stamp}.svg`);
        } else {
          const png = await svgToPngBlob(svg, exportBackground);
          downloadBlob(png, `${baseName}${stamp}.png`);
        }
      }
      setShowExportModal(false);
    } catch (error) {
      setExportError(error instanceof Error ? error.message : '导出失败，请重试');
    } finally {
      setIsExporting(false);
    }
  };

  // 只有「点选的历史版本 XML 确实加载完成」时，画布上下文才是那一版；
  // 否则 currentXml 会回退到会话最新成果，标题也必须跟着回退，避免张冠李戴。
  const usingPreviewXml = !!previewMessageId && !!previewXml;
  const contextTargetMessage = usingPreviewXml
    ? messages.find((message) => message.id === previewMessageId)
    : [...messages].reverse().find((message) => message.role === 'agent'
      && (message.kernelArtifactId || message.assetId));
  const contextTargetIndex = contextTargetMessage ? messages.findIndex((message) => message.id === contextTargetMessage.id) : -1;
  const canvasContextLabel = contextTargetMessage && contextTargetIndex >= 0
    ? artifactTitleFor(contextTargetMessage, contextTargetIndex)
    : (currentSession?.title || '当前画布');
  const canvasContextAsset = previewAssetId
    ? assetHistory.find((asset) => String(asset.id) === String(previewAssetId))
    : undefined;
  const canvasContextVersion = contextTargetMessage?.kernelVersion ?? canvasContextAsset?.version;
  const canvasContextNodes = contextTargetMessage?.nodeCount;
  const canvasContextEdges = contextTargetMessage?.edgeCount;
  const selectedExportOption = exportOptions.find((option) => option.key === exportTargetKey);
  const exportOutputWidth = exportBaseSize ? exportBaseSize.width * exportScale : null;
  const exportOutputHeight = exportBaseSize ? exportBaseSize.height * exportScale : null;
  const exportTransparent = exportFormat === 'png' && exportBackground === 'transparent';

  return (
    <div className="flex flex-col h-screen w-full overflow-hidden bg-[#F7F9FB] text-[#191C1E] font-sans">
      {notice && (
        <div className="fixed inset-x-0 top-4 z-[200] flex justify-center px-4 pointer-events-none">
          <div
            role="alert"
            className={`pointer-events-auto flex items-start gap-2.5 max-w-[520px] rounded-xl border px-4 py-3 shadow-lg animate-in fade-in slide-in-from-top-2 duration-200 ${
              notice.kind === 'error'
                ? 'bg-[#FFF4F4] border-[#F5C2C2] text-[#8B1E1E]'
                : notice.kind === 'success'
                  ? 'bg-[#F0FBF7] border-[#B7E4D5] text-[#0F6B4F]'
                  : 'bg-white border-[#E0E3E5] text-[#191C1E]'
            }`}
          >
            <span className="mt-0.5 text-[13px] leading-none">
              {notice.kind === 'error' ? '⚠️' : notice.kind === 'success' ? '✓' : 'ℹ️'}
            </span>
            <span className="text-[12px] leading-relaxed break-words">{notice.message}</span>
            <button
              onClick={() => setNotice(null)}
              className="ml-1 mt-0.5 text-current/60 hover:text-current transition-colors"
              aria-label="关闭提示"
            >
              <Icons.Close className="w-3.5 h-3.5" />
            </button>
          </div>
        </div>
      )}
      {/* Header - Studio workspace bar */}
      <header className="h-14 px-5 bg-white border-b border-[#E0E3E5] flex items-center justify-between gap-4 shrink-0 z-40 relative">
        <div className="flex items-center gap-3 min-w-0">
          <div className="w-8 h-8 rounded bg-[#0037B0] text-white flex items-center justify-center shrink-0">
            <svg xmlns="http://www.w3.org/2000/svg" width="18" height="18" viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="2" strokeLinecap="round" strokeLinejoin="round">
              <rect x="3" y="3" width="7" height="7" rx="1"></rect>
              <rect x="14" y="3" width="7" height="7" rx="1"></rect>
              <rect x="3" y="14" width="7" height="7" rx="1"></rect>
              <rect x="14" y="14" width="7" height="7" rx="1"></rect>
            </svg>
          </div>
          <span className="font-semibold text-[15px] text-[#191C1E] whitespace-nowrap">图构 DrawIO</span>
          <span className="text-[#E0E3E5] select-none" aria-hidden="true">/</span>
          <nav aria-label="当前工作空间路径" className="flex items-center gap-1.5 min-w-0">
            <span className="text-xs text-[#5C5F61] truncate">工作空间</span>
            <Icons.ChevronRight className="w-3.5 h-3.5 text-[#8E90A0] shrink-0" />
            <span className="text-xs text-[#5C5F61] truncate max-w-[120px]">{currentGroup?.name || '默认分组'}</span>
            <Icons.ChevronRight className="w-3.5 h-3.5 text-[#8E90A0] shrink-0" />
            <h1 className="text-sm font-semibold text-[#191C1E] truncate max-w-[260px]">
              {currentSession?.title || '未命名绘图'}
            </h1>
          </nav>
        </div>

        <div className="flex items-center gap-2 shrink-0">
          {leftSidebarCollapsed && (
            <button
              onClick={() => setLeftSidebarCollapsed(false)}
              className="p-2 text-[#5C5F61] hover:text-[#0037B0] hover:bg-[#F2F4F6] rounded-lg transition-colors"
              title="展开工作空间"
            >
              <Icons.MessageSquare className="w-4 h-4" />
            </button>
          )}

          <button
            onClick={() => setShowXmlPreview((value) => !value)}
            className="inline-flex items-center gap-1.5 px-3 py-1.5 rounded-lg bg-white border border-[#E0E3E5] text-[#191C1E] hover:bg-[#F2F4F6] transition-colors text-xs font-medium"
          >
            <Icons.Code className="w-4 h-4 text-[#5C5F61]" />
            {showXmlPreview ? '返回画布' : '查看 XML'}
          </button>

          <button
            onClick={openExportModal}
            disabled={exportOptions.length === 0 && !currentXml}
            className="inline-flex items-center gap-1.5 px-3 py-1.5 rounded-lg bg-[#0037B0] text-white hover:bg-[#1D4ED8] transition-colors text-xs font-medium disabled:opacity-40 disabled:cursor-not-allowed"
          >
            <Icons.Download className="w-4 h-4" />
            导出图表
          </button>

          <div className="h-6 w-px bg-[#E0E3E5]" />

          <div className="flex items-center gap-2 px-3 py-1.5 bg-[#F2F4F6] rounded-full border border-[#E0E3E5]">
            <span className="w-1.5 h-1.5 rounded-full bg-[#15803D]" />
            <span className="text-[11px] font-medium text-[#5C5F61] max-w-[90px] truncate">{currentUser || 'Guest'}</span>
          </div>

          <button
            onClick={() => router.push('/')}
            className="inline-flex items-center gap-1 px-2.5 py-1.5 rounded-lg text-xs text-[#5C5F61] hover:text-[#191C1E] hover:bg-[#F2F4F6] transition-colors"
            title="返回工作台"
          >
            <Icons.ChevronRight className="w-4 h-4 rotate-180" />
            工作台
          </button>

          <button
            onClick={handleLogout}
            className="p-2 text-[#8E90A0] hover:text-[#BA1A1A] hover:bg-[#FFDAD6] rounded-lg transition-colors"
            title="退出登录"
          >
            <Icons.Logout className="w-4 h-4" />
          </button>

          {!isChatOpen && (
            <button
              onClick={() => setIsChatOpen(true)}
              className="p-2 text-[#0037B0] bg-[#E8EEFF] hover:bg-[#CAD3FF] rounded-lg transition-colors"
              title="打开对话"
            >
              <Icons.Chat className="w-4 h-4" />
            </button>
          )}
        </div>
      </header>
      
      {/* Main Layout */}
      <div className="flex flex-1 w-full overflow-hidden relative">
        {/* Left Pane - Workspace & Sessions */}
        <aside
          ref={leftSidebarRef}
          aria-label="工作空间与对话任务"
          className={`bg-[#F2F4F6] text-[#191C1E] flex flex-col border-r border-[#E0E3E5] shrink-0 z-30 overflow-hidden transition-[width] ${leftSidebarCollapsed ? 'duration-300' : ''}`}
          style={{ width: leftSidebarCollapsed ? 0 : leftSidebarWidth }}
        >
          <div className="p-3 flex flex-col gap-2.5 border-b border-[#E0E3E5] shrink-0">
            <div className="flex items-center justify-between">
              <span className="text-[11px] font-medium uppercase tracking-wider text-[#5C5F61]">工作空间</span>
              <div className="flex items-center gap-0.5">
                <button
                  onClick={() => setShowGroupModal(true)}
                  className="p-1.5 text-[#5C5F61] hover:text-[#0037B0] hover:bg-[#E6E8EA] rounded-md transition-colors"
                  title="新建分组"
                >
                  <Icons.Plus className="w-4 h-4" />
                </button>
                <button
                  onClick={() => setLeftSidebarCollapsed(true)}
                  className="p-1.5 text-[#5C5F61] hover:text-[#0037B0] hover:bg-[#E6E8EA] rounded-md transition-colors"
                  title="收起工作空间"
                >
                  <Icons.Close className="w-3.5 h-3.5" />
                </button>
              </div>
            </div>
            <label className="relative flex items-center w-full">
              <Icons.Search className="absolute left-2.5 w-3.5 h-3.5 text-[#8E90A0] pointer-events-none" />
              <input
                type="search"
                value={sessionSearch}
                onChange={(e) => setSessionSearch(e.target.value)}
                placeholder="搜索会话..."
                className="w-full rounded-lg bg-white border border-[#E0E3E5] pl-8 pr-2.5 py-1.5 text-xs text-[#191C1E] placeholder:text-[#8E90A0] focus:border-[#006A63] focus:ring-1 focus:ring-[#006A63] focus:outline-none"
              />
            </label>
          </div>

          <div className="flex-1 overflow-y-auto p-2 flex flex-col gap-3 scrollbar-thin scrollbar-thumb-[#C4C5D7] scrollbar-track-transparent">
            {visibleGroups.map((group) => {
              const isActiveGroup = currentGroupId === group.id;
              const isCollapsed = collapsedGroupIds.includes(group.id);
              return (
                <section key={group.id} className="flex flex-col gap-1.5" aria-label={`分组 ${group.name}`}>
                  <div
                    onClick={() => handleSwitchGroup(group.id)}
                    className={`group flex items-center gap-1.5 px-1.5 py-1.5 rounded-lg cursor-pointer transition-colors ${
                      isActiveGroup ? 'bg-white/80' : 'hover:bg-white/60'
                    }`}
                  >
                    <button
                      onClick={(e) => {
                        e.stopPropagation();
                        toggleGroupCollapsed(group.id);
                      }}
                      className="p-0.5 rounded text-[#8E90A0] hover:text-[#191C1E] transition-colors shrink-0"
                      title={isCollapsed ? '展开分组会话' : '折叠分组会话'}
                      aria-expanded={!isCollapsed}
                      aria-label={isCollapsed ? '展开分组会话' : '折叠分组会话'}
                    >
                      <Icons.ChevronRight className={`w-3.5 h-3.5 transition-transform ${isCollapsed ? '' : 'rotate-90'}`} />
                    </button>
                    <span className="w-2 h-2 rounded-full shrink-0" style={{ backgroundColor: group.color }} />
                    <Icons.Folder className={`w-4 h-4 shrink-0 ${isActiveGroup ? 'text-[#0037B0]' : 'text-[#8E90A0]'}`} />
                    <span className={`text-xs font-medium truncate flex-1 ${isActiveGroup ? 'text-[#191C1E]' : 'text-[#5C5F61]'}`} title={group.name}>
                      {group.name}
                    </span>
                    <span className="font-mono text-[10px] text-[#8E90A0] tabular-nums">{group.sessions.length}</span>
                    <button
                      onClick={(e) => {
                        e.stopPropagation();
                        finalizeNewChat(group.id);
                      }}
                      className="p-1 rounded-md text-[#8E90A0] hover:text-[#006A63] hover:bg-[#E0F7F4] opacity-0 group-hover:opacity-100 transition-all"
                      title="在此分组新建会话"
                    >
                      <Icons.Plus className="w-3.5 h-3.5" />
                    </button>
                  </div>

                  {!isCollapsed && group.sessions.map((session) => (
                    <div
                      key={session.id}
                      onClick={() => handleSwitchSession(session.id)}
                      onDoubleClick={(e) => { e.stopPropagation(); handleDoubleClickSession(session); }}
                      className={`
                        group flex items-center gap-2 ml-3 px-2.5 py-2.5 rounded-lg cursor-pointer transition-all border
                        ${currentSessionId === session.id
                          ? 'bg-white border-[#C4C5D7] shadow-sm'
                          : 'bg-transparent border-transparent hover:bg-white/70'
                        }
                      `}
                    >
                      <div className="flex-1 min-w-0">
                        <div className={`text-xs font-medium truncate ${currentSessionId === session.id ? 'text-[#0037B0]' : 'text-[#191C1E]'}`} title={session.title}>
                          {session.title}
                        </div>
                        <div className="text-[10px] mt-1 text-[#8E90A0] tabular-nums">
                          {new Date(session.lastModified).toLocaleDateString('zh-CN', { month: '2-digit', day: '2-digit' })} · {new Date(session.lastModified).toLocaleTimeString([], { hour: '2-digit', minute: '2-digit' })}
                        </div>
                      </div>
                      <button
                        onClick={(e) => handleDeleteSession(e, session.id)}
                        className="p-1.5 rounded-md transition-all opacity-0 group-hover:opacity-100 text-[#8E90A0] hover:text-[#BA1A1A] hover:bg-[#FFDAD6]"
                        title="删除会话"
                      >
                        <Icons.Trash className="w-3.5 h-3.5" />
                      </button>
                    </div>
                  ))}

                  {isActiveGroup && group.sessions.length === 0 && (
                    <button
                      onClick={() => finalizeNewChat(group.id)}
                      className="ml-3 flex items-center gap-1.5 px-2 py-2 rounded-lg text-[11px] text-[#006A63] hover:bg-[#E0F7F4] transition-colors"
                    >
                      <Icons.Plus className="w-3.5 h-3.5" />
                      新建会话
                    </button>
                  )}
                </section>
              );
            })}

            {visibleGroups.length === 0 && (
              <div className="text-center py-10 text-[11px] text-[#8E90A0]">
                {sessionSearch ? '没有匹配的会话' : '还没有分组'}
              </div>
            )}

            <button
              onClick={() => setShowGroupModal(true)}
              className="flex items-center gap-1.5 px-2 py-1.5 rounded-lg text-[11px] text-[#006A63] hover:bg-[#E0F7F4] transition-colors"
            >
              <Icons.Plus className="w-3.5 h-3.5" />
              新建分组
            </button>
          </div>

          <div className="p-3 border-t border-[#E0E3E5] flex items-center justify-between shrink-0">
            <span className="text-[10px] text-[#8E90A0]">已保存 {sessions.length} 个图表项目</span>
            <Icons.Cloud className="w-4 h-4 text-[#15803D]" />
          </div>
        </aside>

        {/* 左侧栏拖拽分隔条 */}
        {!leftSidebarCollapsed && (
          <div
            onMouseDown={(e) => handleSidebarDragStart('left', e)}
            className="w-1 shrink-0 cursor-col-resize bg-transparent hover:bg-[#80D5CB]/60 active:bg-[#006A63] transition-colors z-30"
            title="拖动调整宽度"
          />
        )}

        {/* Center Pane - Draw.io Canvas Stage */}
        <main
          aria-label="Draw.io 图表画布"
          className="relative flex-1 bg-[#F7F9FB] flex flex-col overflow-hidden"
          style={{
            minWidth: '50%',
            backgroundImage: 'radial-gradient(#C7C6C5 1px, transparent 1px)',
            backgroundSize: '20px 20px',
          }}
        >
          <div className="relative p-4 flex items-center justify-between gap-3 pointer-events-none z-30">
            <div className="pointer-events-auto inline-flex items-center gap-2 px-3 py-1.5 rounded-full bg-white border border-[#E0E3E5] shadow-sm min-w-0">
              <span className={`w-1.5 h-1.5 rounded-full ${currentXml ? 'bg-[#15803D]' : 'bg-[#B9BCC4]'}`} />
              <span className="text-[10px] text-[#8E90A0]">当前画布</span>
              <span className="text-[#E0E3E5]">|</span>
              <span
                className="text-[11px] font-medium text-[#191C1E] max-w-[220px] truncate"
                title={currentXml ? canvasContextLabel : '尚未生成图表'}
              >
                {currentXml ? canvasContextLabel : '尚未生成图表'}
              </span>
              {currentXml && canvasContextVersion && (
                <span className="text-[10px] text-[#0037B0] bg-[#E8EEFF] px-1.5 py-0.5 rounded tabular-nums">
                  v{canvasContextVersion}
                </span>
              )}
              {currentXml && typeof canvasContextNodes === 'number' && (
                <span className="text-[10px] text-[#8E90A0] tabular-nums whitespace-nowrap">
                  {canvasContextNodes} 节点 · {canvasContextEdges ?? 0} 连线
                </span>
              )}
            </div>

            <div className="pointer-events-auto flex items-center gap-2">
              {previewXml && !streamingXml && (
                <div className="inline-flex items-center gap-2 pl-2.5 pr-1 py-1 rounded-full bg-[#FFF7E6] border border-[#F5D9A0] shadow-sm">
                  <span className="text-[11px] text-[#8A5A00]">历史版本</span>
                  <button
                    onClick={backToLatest}
                    className="px-2 py-0.5 rounded-full text-[11px] font-medium text-[#8A5A00] hover:bg-[#F5D9A0]/60 transition-colors"
                  >
                    回到最新
                  </button>
                </div>
              )}
              {assetHistory.length > 0 && (
                <div className="relative">
                  <button
                    onClick={() => setHistoryOpen((open) => !open)}
                    className="inline-flex items-center gap-1 px-2.5 py-1.5 rounded-lg text-[11px] bg-white text-[#191C1E] border border-[#E0E3E5] shadow-sm hover:border-[#C4C5D7] transition-colors"
                    title="查看该会话的历史生成结果"
                  >
                    <Icons.History className="w-3.5 h-3.5" />
                    历史 {assetHistory.length}
                  </button>
                  {historyOpen && (
                    <div className="absolute right-0 top-full mt-1 w-64 max-h-72 overflow-y-auto rounded-xl border border-[#E0E3E5] bg-white shadow-xl z-50 p-1">
                      {assetHistory.map((asset) => {
                        const metric = asset.turnId ? metricsByTurn[asset.turnId] : undefined;
                        const hint = xmlContentHint(asset.content);
                        return (
                        <button
                          key={`${asset.source || 'platform'}-${asset.id}`}
                          onClick={() => previewServerAsset(asset)}
                          className={`w-full text-left px-2.5 py-2 rounded-lg transition-colors ${
                            previewAssetId === asset.id ? 'bg-[#E8EEFF]' : 'hover:bg-[#F2F4F6]'
                          }`}
                        >
                          <div className="text-[11px] font-medium text-[#191C1E] truncate" title={historyLabel(asset)}>
                            {historyLabel(asset)}
                          </div>
                          <div className="flex items-center justify-between gap-2 text-[10px] text-[#8E90A0] tabular-nums">
                            <span className="truncate">{asset.summary || hint || '历史快照'}</span>
                            <span className="shrink-0">
                              {new Date(asset.createdAt).toLocaleString('zh-CN', { month: '2-digit', day: '2-digit', hour: '2-digit', minute: '2-digit' })}
                            </span>
                          </div>
                          {metric && (
                            <div className="mt-0.5 text-[10px] text-[#8E90A0] tabular-nums">
                              {metric.totalTokens > 0 ? `${metric.totalTokens} tokens · ` : ''}
                              {(metric.durationMs / 1000).toFixed(1)}s
                            </div>
                          )}
                        </button>
                        );
                      })}
                    </div>
                  )}
                </div>
              )}
              <button
                onClick={openEditor}
                disabled={!currentXml || isSending}
                className="inline-flex items-center gap-1.5 px-3 py-1.5 rounded-lg text-[11px] bg-[#E0F7F4] text-[#00504A] border border-[#9AF0E5] shadow-sm hover:bg-[#B8F2E8] transition-colors disabled:opacity-40 disabled:cursor-not-allowed"
              >
                <Icons.Sparkles className="w-3.5 h-3.5" />
                手动微调
              </button>
            </div>
          </div>

          <div className="relative flex-1 mx-4 mb-4 rounded-xl overflow-hidden border border-[#E0E3E5] bg-white shadow-sm">
            {/* 默认展示态：官方 viewer-static 轻量渲染，不挂载重型编辑器 iframe */}
            <DrawioViewer
              ref={viewerRef}
              xml={currentXml}
              onEdit={openEditor}
            />

            {showXmlPreview && (
              <div className="absolute inset-0 z-20 bg-white flex flex-col">
                <div className="px-4 py-2.5 border-b border-[#E0E3E5] flex items-center justify-between gap-3 shrink-0">
                  <span className="font-mono text-[11px] text-[#191C1E] truncate">
                    {currentSession?.title || 'diagram'}.drawio (mxGraphModel XML)
                  </span>
                  <span className="text-[10px] text-[#006A63] shrink-0">可直接导入 draw.io / diagrams.net</span>
                </div>
                <pre className="flex-1 overflow-auto p-4 font-mono text-[11px] leading-relaxed text-[#191C1E] bg-[#F2F4F6]">
                  {currentXml || '当前会话还没有画布 XML。'}
                </pre>
              </div>
            )}
          </div>
        </main>

        {/* Chat Sidebar - Modern & Elegant */}
        {/* 右侧聊天栏拖拽分隔条 */}
        {isChatOpen && (
          <div
            onMouseDown={(e) => handleSidebarDragStart('right', e)}
            className="w-1 shrink-0 cursor-col-resize bg-transparent hover:bg-[#80D5CB]/60 active:bg-[#006A63] transition-colors z-30"
            title="拖动调整宽度"
          />
        )}
        <div
          ref={chatPanelRef}
          className={`
            border-l border-[#E0E3E5] bg-[#F2F4F6] flex flex-col transition-all duration-300 ease-[cubic-bezier(0.25,0.1,0.25,1)]
            ${isChatOpen ? 'translate-x-0' : 'w-0 translate-x-full opacity-0 overflow-hidden'}
            z-20 overflow-hidden
          `}
          style={{ width: isChatOpen ? chatPanelWidth : 0 }}
        >
          {/* Chat Header */}
          <div className="p-3 border-b border-[#E0E3E5] flex flex-col gap-1.5 shrink-0 bg-white sticky top-0 z-10">
            <div className="flex items-center justify-between gap-2">
              <div className="flex items-center gap-2 min-w-0">
                <Icons.Chat className="w-4 h-4 text-[#0037B0]" />
                <h2 className="text-sm font-semibold text-[#191C1E] truncate">对话</h2>
                <span className="text-[10px] text-[#8E90A0] truncate">每一轮成果都保留在消息记录中</span>
              </div>
              <button
                onClick={() => setIsChatOpen(false)}
                className="p-1.5 text-[#8E90A0] hover:text-[#191C1E] hover:bg-[#F2F4F6] rounded-md transition-colors shrink-0"
                title="收起对话"
              >
                <Icons.Close className="w-4 h-4" />
              </button>
            </div>
            <div className="flex items-center gap-1.5 text-[10px] text-[#5C5F61]">
              <Icons.Bot className="w-3.5 h-3.5 text-[#006A63]" />
              <span className="truncate">{selectedAgent?.agentName || 'DrawIO 智能体'}</span>
              <span className="ml-auto inline-flex items-center gap-1 text-[#15803D] shrink-0">
                <span className="w-1.5 h-1.5 rounded-full bg-[#15803D]" />
                Online
              </span>
            </div>
          </div>

          {/* Messages Area */}
          <div
            ref={messagesContainerRef}
            onMouseUp={handleMessagesMouseUp}
            onScroll={() => setSelectionQuote(null)}
            className="relative flex-1 overflow-y-auto p-4 space-y-5 bg-[#F7F9FB] scrollbar-thin scrollbar-thumb-[#C4C5D7] scrollbar-track-transparent"
          >
            {/* 选中文字后的「引用这句」浮层 */}
            {selectionQuote && (
              <div
                className="absolute z-40 -translate-x-1/2"
                style={{ top: selectionQuote.top, left: selectionQuote.left }}
              >
                <button
                  type="button"
                  onMouseDown={(e) => e.preventDefault()}
                  onClick={quoteSelection}
                  className="inline-flex items-center gap-1 px-2.5 py-1 rounded-lg bg-[#191C1E] text-white text-[11px] font-medium shadow-lg hover:bg-[#0037B0] transition-colors"
                  title="把选中的文字作为本轮参考"
                >
                  <Icons.Chat className="w-3 h-3" />
                  引用这句
                </button>
              </div>
            )}
            {!currentSessionId && (
              <div className="h-full min-h-[240px] flex flex-col items-center justify-center gap-3 text-center px-6">
                <div className="w-12 h-12 rounded-2xl bg-white border border-[#E0E3E5] shadow-sm flex items-center justify-center text-[#006A63]">
                  <Icons.Chat className="w-6 h-6" />
                </div>
                <p className="text-sm font-medium text-[#191C1E]">
                  {sessions.length > 0 ? '选择一个会话开始' : '还没有进行中的会话'}
                </p>
                <p className="text-xs text-[#8E90A0] max-w-[240px] leading-relaxed">
                  {sessions.length > 0
                    ? '从左侧点选一个会话继续，或新建一个会话。'
                    : '新建一个会话开始绘图，或在左侧分组标题右侧点「+」。'}
                </p>
                <button
                  onClick={handleNewChat}
                  className="inline-flex items-center gap-1.5 px-3 py-1.5 rounded-lg text-xs font-medium bg-[#0037B0] text-white hover:bg-[#1D4ED8] transition-colors"
                >
                  <Icons.Plus className="w-3.5 h-3.5" />
                  新建会话
                </button>
              </div>
            )}

            {messages.map((msg, index) => {
              return (
                <div 
                  key={`${msg.id}-${index}`} 
                  className={`flex gap-3 ${msg.role === 'user' ? 'flex-row-reverse' : 'flex-row'}`}
                >
                  <div className={`
                    shrink-0 w-7 h-7 rounded-full flex items-center justify-center mt-1
                    ${msg.role === 'user'
                      ? 'bg-[#E8EEFF] text-[#0037B0]'
                      : 'bg-white text-[#006A63] border border-[#E0E3E5]'
                    }
                  `}>
                    {msg.role === 'user' ? <Icons.User className="w-4 h-4" /> : <Icons.Bot className="w-4 h-4" />}
                  </div>

                  <div className="flex flex-col max-w-[85%] w-full">
                      <span className={`text-[10px] mb-1.5 font-medium text-[#8E90A0] ${msg.role === 'user' ? 'text-right' : 'text-left'}`}>
                          {msg.role === 'user' ? '你' : 'Agent'}
                      </span>
                      
                      <div className={`flex flex-col gap-2 ${msg.role === 'user' ? 'items-end' : 'items-start'}`}>
                        {/* 思考过程：折叠行（尖头箭头），展开后逐条展示步骤 */}
                        {msg.role === 'agent' && ((msg.steps && msg.steps.length > 0) || msg.reasoning) && (
                          <details className="w-full group/details" open={index === messages.length - 1 && isSending}>
                            <summary className="inline-flex items-center gap-1.5 cursor-pointer select-none text-[11px] font-medium text-[#5C5F61] hover:text-[#191C1E] transition-colors">
                              <Icons.ChevronRight className="w-3 h-3 transition-transform group-open/details:rotate-90" />
                              <span className="group-open/details:hidden">
                                {`思考过程 · ${msg.steps && msg.steps.length > 0 ? msg.steps.length : 1} 步`}
                              </span>
                              <span className="hidden group-open/details:inline">收起思考过程</span>
                            </summary>
                            <div className="mt-2 flex flex-col gap-2.5 pl-3 border-l border-[#E0E3E5]">
                              {msg.steps && msg.steps.length > 0 ? (
                                msg.steps.map((step, idx) => (
                                  <div key={idx} className="flex flex-col gap-1">
                                    <div className="flex items-center gap-1.5 text-[11px] font-medium text-[#5C5F61]">
                                      {step.status === 'running' ? (
                                        <Icons.Loader className="w-3 h-3 text-[#0037B0]" />
                                      ) : (
                                        <span className="text-[#15803D]">✓</span>
                                      )}
                                      <span>{step.label}</span>
                                    </div>
                                    {step.content && (
                                      <div className="text-[11px] leading-relaxed text-[#8E90A0] prose prose-sm prose-slate max-w-none prose-p:my-1 prose-pre:my-2 prose-pre:bg-[#F2F4F6] prose-pre:text-[#191C1E]">
                                        <ReactMarkdown remarkPlugins={[remarkGfm]}>{step.content}</ReactMarkdown>
                                      </div>
                                    )}
                                  </div>
                                ))
                              ) : (
                                <div className="text-[11px] leading-relaxed text-[#8E90A0] prose prose-sm prose-slate max-w-none prose-p:my-1 prose-pre:my-2 prose-pre:bg-[#F2F4F6] prose-pre:text-[#191C1E]">
                                  <ReactMarkdown remarkPlugins={[remarkGfm]}>{msg.reasoning || ''}</ReactMarkdown>
                                </div>
                              )}
                            </div>
                          </details>
                        )}

                        {/* 用户消息显式引用的上下文：以卡片回显「这一轮带了什么」 */}
                        {msg.role === 'user' && msg.references && msg.references.length > 0 && (
                          <div className="flex flex-col gap-1.5 items-end max-w-full">
                            {msg.references.map((reference, referenceIndex) => (
                              <div
                                key={`${msg.id}-ref-${referenceIndex}`}
                                className="max-w-[280px] rounded-lg border border-[#E0E3E5] bg-white px-2.5 py-1.5"
                                title={reference.snippet || reference.label}
                              >
                                <div className="flex items-center gap-1.5 text-[10px] font-medium text-[#5C5F61]">
                                  {reference.kind === 'canvas'
                                    ? <Icons.Layers className="w-3 h-3 text-[#006A63] shrink-0" />
                                    : <Icons.Chat className="w-3 h-3 text-[#5C5F61] shrink-0" />}
                                  <span className="truncate">
                                    {reference.kind === 'canvas' ? `画布 · ${reference.label}` : '文本引用'}
                                  </span>
                                </div>
                                {reference.snippet && (
                                  <p className="mt-0.5 text-[10px] leading-relaxed text-[#8E90A0] line-clamp-2">
                                    {reference.snippet}
                                  </p>
                                )}
                              </div>
                            ))}
                          </div>
                        )}

                        {/* 用户消息携带的附件：图片直接回显，文本附件显示文件名 */}
                        {msg.role === 'user' && msg.attachments && msg.attachments.length > 0 && (
                          <div className="flex flex-wrap gap-2 justify-end max-w-full">
                            {msg.attachments.map((attachment, attachmentIndex) => (
                              attachment.previewUrl ? (
                                <a
                                  key={`${msg.id}-att-${attachmentIndex}`}
                                  href={attachment.previewUrl}
                                  target="_blank"
                                  rel="noopener noreferrer"
                                  title={attachment.name}
                                  className="block rounded-lg overflow-hidden border border-[#E0E3E5] bg-white max-w-[180px]"
                                >
                                  {/* eslint-disable-next-line @next/next/no-img-element */}
                                  <img
                                    src={attachment.previewUrl}
                                    alt={attachment.name}
                                    className="max-h-[160px] w-auto object-contain"
                                  />
                                </a>
                              ) : (
                                <span
                                  key={`${msg.id}-att-${attachmentIndex}`}
                                  title={attachment.text || attachment.name}
                                  className="inline-flex items-center gap-1 max-w-[220px] px-2 py-1 rounded-md bg-[#F2F4F6] border border-[#E0E3E5] text-[10px] text-[#5C5F61]"
                                >
                                  <Icons.Paperclip className="w-3 h-3 shrink-0" />
                                  <span className="truncate">{attachment.name}</span>
                                </span>
                              )
                            ))}
                          </div>
                        )}

                        {/* 消息正文：用户为蓝色气泡，Agent 为普通文本 */}
                        {msg.content && (
                          msg.role === 'user' ? (
                            <div className="p-3 text-[13px] leading-relaxed whitespace-pre-wrap w-fit bg-[#0037B0] text-white rounded-xl rounded-tr-sm">
                              {msg.content}
                            </div>
                          ) : (
                            <div className="text-[13px] leading-relaxed text-[#191C1E] prose prose-sm prose-slate max-w-none prose-p:my-1 prose-pre:my-2 prose-pre:bg-[#F2F4F6] prose-pre:text-[#191C1E]">
                              <ReactMarkdown remarkPlugins={[remarkGfm]}>{msg.content}</ReactMarkdown>
                            </div>
                          )
                        )}

                        {/* 本轮失败：参考 opencode，在对话里用红色告警行展示异常，
                            让用户知道「这一轮断了、断在哪」，而不是只弹一个顶部 toast。 */}
                        {msg.role === 'agent' && msg.error && (
                          <div className="w-full max-w-[520px] flex items-start gap-2 rounded-lg border border-[#F5C2C0] bg-[#FFF4F3] px-3 py-2 text-[12px] leading-relaxed text-[#B42318]">
                            <Icons.AlertTriangle className="w-4 h-4 mt-0.5 shrink-0" />
                            <div className="flex-1 break-words whitespace-pre-wrap">{msg.error}</div>
                          </div>
                        )}

                        {/* 成果卡片：本轮生成的图表，点击可在画布回看该版本。
                            注意：刷新/切换会话后内存里的 drawIoXml 会被剥离，只剩
                            assetId / kernelArtifactId 引用，这里必须一并识别，否则卡片会消失。 */}
                        {msg.role === 'agent' && (msg.drawIoXml || msg.assetId || msg.kernelArtifactId) && (
                          <div className="group/artifact relative w-full max-w-[320px]">
                          <button
                            onClick={() => previewArtifact(msg)}
                            title="在画布中查看这一版结果"
                            className={`w-full text-left rounded-xl border px-3 py-2.5 transition-all ${
                              previewMessageId === msg.id
                                ? 'border-[#0037B0] bg-[#E8EEFF] shadow-sm'
                                : 'border-[#E0E3E5] bg-white hover:border-[#C4C5D7] hover:shadow-sm'
                            }`}
                          >
                            <div className="flex items-center gap-1.5">
                              <span className="text-[#15803D] text-[12px]">✓</span>
                              <span className="text-[10px] font-medium text-[#006A63] bg-[#E0F7F4] px-1.5 py-0.5 rounded">
                                图表已生成
                              </span>
                              <span className="ml-auto text-[10px] font-medium text-[#0037B0] transition-opacity group-hover/artifact:opacity-0">
                                {previewMessageId === msg.id ? '当前展示' : '查看'}
                              </span>
                            </div>
                            <div className="mt-1 text-[12px] font-medium text-[#191C1E] line-clamp-2">
                              {artifactTitleFor(msg, index)}
                              {xmlContentHint(msg.drawIoXml) && (
                                <span className="ml-1 font-normal text-[#8E90A0]">
                                  · {xmlContentHint(msg.drawIoXml)}
                                </span>
                              )}
                            </div>
                            <div className="mt-0.5 text-[10px] text-[#8E90A0] tabular-nums">
                              {[
                                typeof msg.nodeCount === 'number'
                                  ? `${msg.nodeCount} 个节点 · ${msg.edgeCount ?? 0} 条连线`
                                  : null,
                                msg.kernelVersion ? `v${msg.kernelVersion}` : null,
                                'Draw.io',
                                formatVersionTime(msg.timestamp),
                              ].filter(Boolean).join(' · ') || '点击在画布中查看该版本图表'}
                            </div>
                          </button>

                            {/* 悬浮操作：引用这一版 / 添加备注 */}
                            <div className="absolute right-1.5 top-1.5 flex items-center gap-1 opacity-0 group-hover/artifact:opacity-100 focus-within:opacity-100 transition-opacity">
                              <button
                                type="button"
                                onClick={() => { void referenceArtifact(msg, artifactTitleFor(msg, index)); }}
                                title="把这一版加入本轮引用"
                                className="inline-flex items-center gap-1 px-1.5 py-1 rounded-md bg-white/95 border border-[#E0E3E5] text-[10px] font-medium text-[#5C5F61] hover:text-[#0037B0] hover:border-[#0037B0] shadow-sm transition-colors"
                              >
                                <Icons.AtSign className="w-3 h-3" />
                                引用
                              </button>
                              <button
                                type="button"
                                onClick={() => startEditNote(msg)}
                                title="给这一版写备注"
                                className="inline-flex items-center justify-center w-6 h-6 rounded-md bg-white/95 border border-[#E0E3E5] text-[#5C5F61] hover:text-[#0037B0] hover:border-[#0037B0] shadow-sm transition-colors"
                              >
                                <Icons.MessageSquare className="w-3 h-3" />
                              </button>
                            </div>

                            {/* 备注：展示态可点击编辑 */}
                            {noteEditingId === msg.id ? (
                              <div className="mt-1.5 rounded-lg border border-[#0037B0] bg-white p-2">
                                <textarea
                                  value={noteDraft}
                                  autoFocus
                                  onChange={(e) => setNoteDraft(e.target.value)}
                                  placeholder="给这一版写点备注，例如「这版布局更紧凑」"
                                  className="w-full h-16 text-[11px] leading-relaxed text-[#191C1E] placeholder:text-[#8E90A0] resize-none focus:outline-none scrollbar-thin"
                                />
                                <div className="mt-1 flex items-center justify-end gap-1.5">
                                  <button
                                    type="button"
                                    onClick={() => { setNoteEditingId(null); setNoteDraft(''); }}
                                    className="px-2 py-0.5 rounded-md text-[10px] font-medium text-[#5C5F61] hover:bg-[#F2F4F6]"
                                  >
                                    取消
                                  </button>
                                  <button
                                    type="button"
                                    onClick={() => saveNote(msg.id)}
                                    className="px-2 py-0.5 rounded-md text-[10px] font-medium bg-[#0037B0] text-white hover:bg-[#1D4ED8]"
                                  >
                                    保存备注
                                  </button>
                                </div>
                              </div>
                            ) : msg.note ? (
                              <button
                                type="button"
                                onClick={() => startEditNote(msg)}
                                title="点击编辑备注"
                                className="mt-1.5 w-full text-left rounded-lg border border-[#F5D9A0] bg-[#FFF7E6] px-2.5 py-1.5 text-[11px] leading-relaxed text-[#8A5A00] whitespace-pre-wrap hover:border-[#E8C77A] transition-colors"
                              >
                                {msg.note}
                              </button>
                            ) : null}
                          </div>
                        )}

                        {/* Empty state while generating */}
                        {msg.role === 'agent' && !msg.content && !msg.reasoning && !msg.drawIoXml && !msg.assetId && !msg.kernelArtifactId && isSending && (
                           <div className="flex gap-1 items-center px-1 py-2">
                             <span className="w-1.5 h-1.5 rounded-full bg-[#006A63] animate-bounce" style={{ animationDelay: '0ms' }}></span>
                             <span className="w-1.5 h-1.5 rounded-full bg-[#006A63] animate-bounce" style={{ animationDelay: '150ms' }}></span>
                             <span className="w-1.5 h-1.5 rounded-full bg-[#006A63] animate-bounce" style={{ animationDelay: '300ms' }}></span>
                           </div>
                        )}
                      </div>
                  </div>
                </div>
              );
            })}

            <div ref={messagesEndRef} />
          </div>

          {/* Input Area */}
          <div className="p-3 bg-white border-t border-[#E0E3E5] shrink-0 relative z-20">
            {/* Quick Actions - Only show when chat is empty (just greeting) */}
            {messages.length <= 1 && currentSessionId && (
              <div className="flex flex-wrap gap-1.5 mb-2.5 animate-in fade-in slide-in-from-bottom-2 duration-300">
                {quickActions.map((action, idx) => (
                  <button
                    key={idx}
                    onClick={() => {
                      setInputValue('');
                      performSendMessage(action.text, action.text);
                    }}
                    className="text-[11px] px-2.5 py-1 bg-[#F2F4F6] text-[#5C5F61] rounded-full hover:bg-[#E6E8EA] transition-colors border border-[#E0E3E5] font-medium"
                  >
                    {action.label}
                  </button>
                ))}
              </div>
            )}

            <div className="rounded-2xl border border-[#E0E3E5] bg-white shadow-[0_1px_2px_rgba(16,24,40,0.04)] focus-within:border-[#0037B0] focus-within:ring-2 focus-within:ring-[#E8EEFF] transition-all">
              {/* 引用 chip 列表 */}
              {contextRefs.length > 0 && (
                <div className="flex flex-wrap gap-1.5 px-3 pt-2.5">
                  {contextRefs.map((ref) => (
                    <span
                      key={ref.id}
                      className="inline-flex items-center gap-1 max-w-[220px] px-2 py-1 rounded-md bg-[#F2F4F6] border border-[#E0E3E5] text-[10px] text-[#5C5F61]"
                      title={ref.kind === 'canvas' ? `引用画布：${ref.label}` : ref.label}
                    >
                      {ref.kind === 'canvas' && <Icons.Layers className="w-3 h-3 text-[#006A63] shrink-0" />}
                      {ref.kind === 'text' && <Icons.Chat className="w-3 h-3 text-[#5C5F61] shrink-0" />}
                      {ref.kind === 'file' && <Icons.Paperclip className="w-3 h-3 text-[#5C5F61] shrink-0" />}
                      {ref.kind === 'image' && <Icons.Paperclip className="w-3 h-3 text-[#0037B0] shrink-0" />}
                      <span className="truncate">{ref.kind === 'canvas' ? `画布 · ${ref.label}` : ref.label}</span>
                      <button
                        type="button"
                        onClick={() => removeContextRef(ref.id)}
                        className="text-[#8E90A0] hover:text-[#93000A] leading-none shrink-0"
                        title="移除该引用"
                      >
                        <Icons.Close className="w-3 h-3" />
                      </button>
                    </span>
                  ))}
                </div>
              )}

              <textarea
                value={inputValue}
                onChange={(e) => {
                  setInputValue(e.target.value);
                  e.target.style.height = 'auto';
                  e.target.style.height = Math.min(e.target.scrollHeight, 300) + 'px';
                }}
                onKeyDown={handleKeyDown}
                placeholder={!currentSessionId
                  ? sessions.length > 0
                    ? '先在左侧选择一个会话...'
                    : '请先在左侧分组下新建会话...'
                  : isSending
                    ? 'AI 正在生成中...'
                    : '描述你的需求，@ 引用画布 / 文本 / 附件，Enter 发送，Shift+Enter 换行'}
                disabled={isSending || !currentSessionId}
                className="w-full px-3.5 pt-3 pb-1 bg-transparent border-none focus:ring-0 text-[13px] text-[#191C1E] placeholder:text-[#8E90A0] resize-none max-h-[300px] min-h-[52px] scrollbar-thin scrollbar-thumb-[#C4C5D7] scrollbar-track-transparent disabled:opacity-50 disabled:cursor-not-allowed leading-relaxed"
                rows={1}
                style={{ height: 'auto', minHeight: '52px' }}
              />

              {/* 底部工具栏：左侧引用/模型，右侧发送 */}
              <div className="flex items-center justify-between gap-2 px-2.5 pb-2 pt-1">
                <div className="flex items-center gap-1 min-w-0">
                  {/* 添加上下文 */}
                  <div className="relative shrink-0">
                    <button
                      type="button"
                      onClick={() => setShowContextMenu((open) => !open)}
                      disabled={isSending || !currentSessionId}
                      title="添加上下文引用"
                      className="inline-flex items-center justify-center w-7 h-7 rounded-lg text-[#5C5F61] hover:bg-[#F2F4F6] disabled:opacity-40 disabled:cursor-not-allowed transition-colors"
                    >
                      <Icons.Plus className="w-4 h-4" />
                    </button>
                    {showContextMenu && (
                      <>
                        <div className="fixed inset-0 z-10" onClick={() => setShowContextMenu(false)} />
                        <div className="absolute bottom-full left-0 mb-1.5 z-20 w-52 rounded-xl border border-[#E0E3E5] bg-white shadow-lg p-1 animate-in fade-in slide-in-from-bottom-1 duration-150">
                          <button
                            type="button"
                            onClick={() => {
                              addCanvasContextRef();
                              setShowContextMenu(false);
                            }}
                            disabled={!currentXml}
                            className="w-full flex items-center gap-2 px-2.5 py-2 rounded-lg text-left text-[12px] text-[#191C1E] hover:bg-[#F2F4F6] disabled:opacity-40 disabled:cursor-not-allowed"
                          >
                            <Icons.Layers className="w-3.5 h-3.5 text-[#006A63]" />
                            <span className="flex-1">引用当前画布</span>
                            {contextRefs.some((ref) => ref.kind === 'canvas') && <span className="text-[10px] text-[#006A63]">已添加</span>}
                          </button>
                          <button
                            type="button"
                            onClick={() => {
                              setShowContextMenu(false);
                              setTextRefDraft('');
                              setShowTextRefModal(true);
                            }}
                            className="w-full flex items-center gap-2 px-2.5 py-2 rounded-lg text-left text-[12px] text-[#191C1E] hover:bg-[#F2F4F6]"
                          >
                            <Icons.Chat className="w-3.5 h-3.5 text-[#5C5F61]" />
                            <span className="flex-1">粘贴文本片段</span>
                          </button>
                          <button
                            type="button"
                            onClick={() => {
                              setShowContextMenu(false);
                              contextFileInputRef.current?.click();
                            }}
                            className="w-full flex items-center gap-2 px-2.5 py-2 rounded-lg text-left text-[12px] text-[#191C1E] hover:bg-[#F2F4F6]"
                          >
                            <Icons.Paperclip className="w-3.5 h-3.5 text-[#5C5F61]" />
                            <span className="flex-1">上传附件 / 图片</span>
                          </button>
                        </div>
                      </>
                    )}
                    <input
                      ref={contextFileInputRef}
                      type="file"
                      accept=".txt,.md,.json,.yaml,.yml,.csv,.xml,.sql,.log,text/*,image/*"
                      multiple
                      className="hidden"
                      onChange={(e) => {
                        void handleContextFiles(e.target.files);
                        e.target.value = '';
                      }}
                    />
                  </div>

                  {/* 模型选择（内嵌，opencode 风格） */}
                  <div className="relative flex items-center min-w-0">
                    <Icons.Sparkles className={`w-3 h-3 ml-1.5 shrink-0 ${selectedCustomModelId !== 'default' ? 'text-[#0037B0]' : 'text-[#8E90A0]'}`} />
                    <select
                      value={selectedCustomModelId}
                      onChange={(e) => {
                        if (e.target.value === 'add_new') {
                          setShowApiConfig(true);
                          e.target.value = selectedCustomModelId;
                        } else {
                          selectCustomModel(e.target.value);
                        }
                      }}
                      className="appearance-none bg-transparent border-none text-[11px] font-medium text-[#5C5F61] focus:ring-0 py-1 pl-1 pr-5 cursor-pointer outline-none max-w-[150px] truncate"
                      title="选择本轮使用的模型"
                    >
                      <option value="default">默认模型</option>
                      {customModels.filter(m => m.enabled).map(m => (
                        <option key={m.id} value={m.id}>{m.name || m.model}</option>
                      ))}
                      <option disabled>──────────</option>
                      <option value="add_new">+ 管理模型</option>
                    </select>
                    <div className="pointer-events-none absolute inset-y-0 right-0 flex items-center px-1 text-[#8E90A0]">
                      <Icons.ChevronDown className="w-3 h-3" />
                    </div>
                  </div>
                </div>

                <div className="flex items-center gap-2 shrink-0">
                  {/* 上下文占用：参考 workbuddy，显示占比，hover 看明细 */}
                  {contextUsage && (
                    <div className="relative group/ctx hidden sm:flex items-center">
                      <div className="flex items-center gap-1.5 px-1.5 py-0.5 rounded-md text-[10px] font-medium tabular-nums cursor-default text-[#5C5F61] hover:bg-[#F2F4F6]">
                        <span
                          className={`w-1.5 h-1.5 rounded-full ${
                            contextUsage.ratio >= 0.9 ? 'bg-[#BA1A1A]'
                              : contextUsage.ratio >= 0.7 ? 'bg-[#B25E00]'
                                : 'bg-[#15803D]'
                          }`}
                        />
                        <span>上下文 {contextUsage.percent}%</span>
                      </div>
                      {/* hover 明细 */}
                      <div className="pointer-events-none absolute bottom-full right-0 mb-2 w-60 rounded-lg border border-[#E0E3E5] bg-white shadow-lg p-3 opacity-0 invisible group-hover/ctx:opacity-100 group-hover/ctx:visible transition-all z-50">
                        <div className="text-[11px] font-semibold text-[#191C1E] mb-2">上下文占用</div>
                        <div className="w-full h-1.5 rounded-full bg-[#F2F4F6] overflow-hidden mb-2">
                          <div
                            className={`h-full rounded-full ${
                              contextUsage.ratio >= 0.9 ? 'bg-[#BA1A1A]'
                                : contextUsage.ratio >= 0.7 ? 'bg-[#B25E00]'
                                  : 'bg-[#15803D]'
                            }`}
                            style={{ width: `${Math.max(2, contextUsage.percent)}%` }}
                          />
                        </div>
                        <dl className="space-y-1 text-[10px] text-[#5C5F61]">
                          <div className="flex justify-between">
                            <dt>已用</dt>
                            <dd className="tabular-nums text-[#191C1E]">{contextUsage.used.toLocaleString()} tokens</dd>
                          </div>
                          <div className="flex justify-between">
                            <dt>窗口</dt>
                            <dd className="tabular-nums">{contextUsage.windowSize.toLocaleString()} tokens</dd>
                          </div>
                          <div className="flex justify-between">
                            <dt>剩余</dt>
                            <dd className="tabular-nums">{(contextUsage.windowSize - contextUsage.used).toLocaleString()} tokens</dd>
                          </div>
                        </dl>
                        <p className="mt-2 pt-2 border-t border-[#F2F4F6] text-[10px] leading-relaxed text-[#8E90A0]">
                          {contextUsage.source === 'live' || contextUsage.source === 'metrics'
                            ? '取自模型返回的真实 usage：本轮单次调用最大 prompt tokens。'
                            : '模型未返回 usage，暂按会话字符数估算。'}
                          接近上限时会自动压缩历史上下文。
                        </p>
                      </div>
                    </div>
                  )}
                  <span className="text-[10px] text-[#8E90A0] hidden sm:inline tabular-nums">
                    {isSending
                      ? (streamProgress || '生成中...')
                      : <><kbd className="px-1 py-0.5 bg-[#F2F4F6] border border-[#E0E3E5] rounded text-[#5C5F61]">Enter</kbd> 发送</>}
                  </span>
                  {isSending ? (
                    <button
                      onClick={handleStopStream}
                      className="inline-flex items-center justify-center w-8 h-8 rounded-lg bg-[#FFDAD6] text-[#93000A] hover:bg-[#FFB4AB] transition-colors"
                      title="停止生成"
                    >
                      <Icons.Square className="w-3.5 h-3.5" />
                    </button>
                  ) : (
                    <button
                      onClick={handleSendMessage}
                      disabled={(!inputValue.trim() && contextRefs.length === 0) || !currentSessionId}
                      className={`
                        inline-flex items-center justify-center w-8 h-8 rounded-lg transition-all
                        ${(inputValue.trim() || contextRefs.length > 0) && currentSessionId
                          ? 'bg-[#0037B0] text-white hover:bg-[#1D4ED8]'
                          : 'bg-[#E6E8EA] text-[#8E90A0] cursor-not-allowed'
                        }
                      `}
                      title="发送消息（Enter）"
                    >
                      <Icons.Send className="w-4 h-4" />
                    </button>
                  )}
                </div>
              </div>
            </div>
          </div>
        </div>
      </div>

      {/* 粘贴文本片段弹窗 */}
      {showTextRefModal && (
        <div className="fixed inset-0 z-[70] bg-[#0F172A]/40 backdrop-blur-sm flex items-center justify-center p-4">
          <div className="w-full max-w-[560px] bg-white rounded-2xl shadow-2xl overflow-hidden">
            <div className="h-12 px-4 border-b border-[#E0E3E5] flex items-center justify-between">
              <h2 className="text-sm font-semibold text-[#191C1E]">粘贴文本片段</h2>
              <button
                type="button"
                onClick={() => setShowTextRefModal(false)}
                className="p-1 rounded-lg text-[#8E90A0] hover:bg-[#F2F4F6]"
              >
                <Icons.Close className="w-4 h-4" />
              </button>
            </div>
            <div className="p-4">
              <textarea
                value={textRefDraft}
                onChange={(e) => setTextRefDraft(e.target.value)}
                placeholder="粘贴需要让 Agent 参考的文本，例如需求说明、接口文档、报错日志…"
                className="w-full h-44 px-3 py-2 rounded-lg border border-[#E0E3E5] text-[13px] text-[#191C1E] placeholder:text-[#8E90A0] resize-none focus:outline-none focus:border-[#0037B0] focus:ring-2 focus:ring-[#E8EEFF] scrollbar-thin"
              />
              <div className="mt-2 flex items-center justify-between">
                <span className="text-[10px] text-[#8E90A0] tabular-nums">
                  {textRefDraft.length} / {CONTEXT_REF_MAX_CHARS} 字符（超出部分会被截断）
                </span>
                <div className="flex items-center gap-2">
                  <button
                    type="button"
                    onClick={() => setShowTextRefModal(false)}
                    className="px-3 py-1.5 rounded-lg text-xs font-medium text-[#5C5F61] hover:bg-[#F2F4F6]"
                  >
                    取消
                  </button>
                  <button
                    type="button"
                    disabled={!textRefDraft.trim()}
                    onClick={() => {
                      addTextContextRef(textRefDraft);
                      setShowTextRefModal(false);
                      setTextRefDraft('');
                    }}
                    className="px-3 py-1.5 rounded-lg text-xs font-medium bg-[#0037B0] text-white hover:bg-[#1D4ED8] disabled:bg-[#E6E8EA] disabled:text-[#8E90A0] disabled:cursor-not-allowed"
                  >
                    添加引用
                  </button>
                </div>
              </div>
            </div>
          </div>
        </div>
      )}

      {/* Full editor - mounted on demand */}
      {isEditorOpen && (
        <div className="fixed inset-0 z-[60] bg-[#0F172A]/60 backdrop-blur-sm flex items-center justify-center p-4">
          <div className="w-full max-w-[1500px] h-[92vh] bg-white rounded-2xl shadow-2xl flex flex-col overflow-hidden">
            <div className="h-14 px-4 border-b border-[#E0E3E5] flex items-center justify-between gap-3 shrink-0">
              <div className="flex items-center gap-2 min-w-0">
                <Icons.Sparkles className="w-4 h-4 text-[#006A63]" />
                <div className="min-w-0">
                  <h2 className="text-sm font-semibold text-[#191C1E] truncate">手动微调图表</h2>
                  <p className="text-[10px] text-[#8E90A0]">完整 Draw.io 编辑器仅在需要时挂载，保存后回写当前会话。</p>
                </div>
              </div>
              <div className="flex items-center gap-2 shrink-0">
                <button
                  type="button"
                  onClick={() => setIsEditorOpen(false)}
                  className="px-3 py-1.5 rounded-lg text-xs font-medium text-[#5C5F61] hover:bg-[#F2F4F6] transition-colors"
                >
                  取消
                </button>
                <button
                  type="button"
                  onClick={handleSaveEditor}
                  className="inline-flex items-center gap-1.5 px-3 py-1.5 rounded-lg text-xs font-medium bg-[#0037B0] text-white hover:bg-[#1D4ED8] transition-colors"
                >
                  <Icons.Download className="w-3.5 h-3.5" />
                  保存并返回
                </button>
              </div>
            </div>
            <div className="flex-1 relative bg-[#F7F9FB]">
              {editorStalled && (
                <div className="absolute z-20 bottom-3 left-3 right-3 flex items-center gap-2 px-3 py-2 rounded-lg bg-[#FFF7E6] border border-[#F5D9A0] shadow-sm">
                  <span className="text-[11px] text-[#8A5A00] flex-1">
                    编辑器长时间未加载：当前网络可能无法访问
                    {' '}
                    {runtimeEnv.drawioEmbedUrl || 'https://embed.diagrams.net'}
                    {' '}
                    。生产环境请部署自托管 draw.io，并设置 NEXT_PUBLIC_DRAWIO_EMBED_URL。
                  </span>
                  <button
                    type="button"
                    onClick={() => {
                      setEditorStalled(false);
                      setEditorReloadKey((key) => key + 1);
                    }}
                    className="px-2.5 py-1 rounded-md text-[11px] font-medium text-[#8A5A00] bg-white border border-[#F5D9A0] hover:bg-[#FFF1D6] transition-colors shrink-0"
                  >
                    重新加载
                  </button>
                </div>
              )}
              {canvasMounted ? (
                <DrawIoEmbed
                  key={editorReloadKey}
                  ref={drawioRef}
                  xml={editorXml}
                  baseUrl={runtimeEnv.drawioEmbedUrl || undefined}
                  autosave={true}
                  onAutoSave={(data) => {
                    editorDraftXmlRef.current = data.xml;
                  }}
                  onSave={(data) => {
                    commitEditorXml(data.xml);
                  }}
                  urlParameters={{
                    ui: 'min',
                    lang: 'zh',
                    spin: true,
                    libraries: true,
                    saveAndExit: false,
                    noSaveBtn: true,
                    noExitBtn: true,
                  }}
                />
              ) : (
                <div className="w-full h-full flex items-center justify-center text-sm text-[#8E90A0]">
                  编辑器加载中...
                </div>
              )}
            </div>
          </div>
        </div>
      )}

      {/* Workspace group modal */}
      {showGroupModal && (
        <div
          className="fixed inset-0 z-[60] bg-[#0F172A]/60 backdrop-blur-sm flex items-center justify-center p-4"
          onClick={(event) => {
            if (event.target === event.currentTarget) setShowGroupModal(false);
          }}
        >
          <div className="w-full max-w-lg bg-white rounded-2xl shadow-2xl overflow-hidden">
            <div className="px-5 py-4 border-b border-[#E0E3E5] flex items-start justify-between gap-3">
              <div>
                <div className="flex items-center gap-2">
                  <Icons.Folder className="w-4 h-4 text-[#0037B0]" />
                  <h2 className="text-sm font-semibold text-[#191C1E]">新建工作空间分组</h2>
                </div>
                <p className="text-[11px] text-[#8E90A0] mt-1">按项目归档多次对话任务，同一分组共享上下文记忆。</p>
              </div>
              <button
                type="button"
                onClick={() => setShowGroupModal(false)}
                className="p-1.5 text-[#8E90A0] hover:text-[#191C1E] hover:bg-[#F2F4F6] rounded-md transition-colors"
              >
                <Icons.Close className="w-4 h-4" />
              </button>
            </div>

            <div className="p-5 space-y-4">
              <label className="block">
                <span className="block text-[11px] font-medium text-[#5C5F61] mb-1.5">工作空间名称</span>
                <input
                  value={newGroupName}
                  onChange={(event) => setNewGroupName(event.target.value)}
                  placeholder="例如：知识库 RAG 项目"
                  autoFocus
                  className="w-full rounded-lg border border-[#E0E3E5] px-3 py-2 text-sm text-[#191C1E] placeholder:text-[#8E90A0] focus:border-[#0037B0] focus:ring-2 focus:ring-[#E8EEFF] focus:outline-none"
                />
              </label>

              <div>
                <span className="block text-[11px] font-medium text-[#5C5F61] mb-1.5">分组标识色</span>
                <div className="flex items-center gap-2">
                  {GROUP_COLORS.map((color) => (
                    <button
                      key={color}
                      type="button"
                      onClick={() => setNewGroupColor(color)}
                      className={`w-7 h-7 rounded-full border-2 transition-transform ${newGroupColor === color ? 'border-[#191C1E] scale-110' : 'border-transparent'}`}
                      style={{ backgroundColor: color }}
                      aria-label={`选择分组颜色 ${color}`}
                    />
                  ))}
                </div>
              </div>

              <label className="block">
                <span className="block text-[11px] font-medium text-[#5C5F61] mb-1.5">首个会话任务名称（可选）</span>
                <input
                  value={newGroupFirstSession}
                  onChange={(event) => setNewGroupFirstSession(event.target.value)}
                  placeholder="例如：RAG 数据流图"
                  className="w-full rounded-lg border border-[#E0E3E5] px-3 py-2 text-sm text-[#191C1E] placeholder:text-[#8E90A0] focus:border-[#0037B0] focus:ring-2 focus:ring-[#E8EEFF] focus:outline-none"
                />
              </label>

              <div className="rounded-lg bg-[#F2F4F6] border border-[#E0E3E5] px-3 py-2.5 flex items-start gap-2">
                <Icons.Cloud className="w-4 h-4 text-[#006A63] mt-0.5 shrink-0" />
                <p className="text-[11px] leading-relaxed text-[#5C5F61]">
                  分组下可以没有会话；新建多个会话时会复用同一个 ADK 记忆，模型能记住该项目之前的讨论。
                </p>
              </div>
            </div>

            <div className="px-5 py-3 border-t border-[#E0E3E5] bg-[#F7F9FB] flex justify-end gap-2">
              <button
                type="button"
                onClick={() => setShowGroupModal(false)}
                className="px-3 py-1.5 rounded-lg text-xs font-medium text-[#5C5F61] hover:bg-[#E6E8EA] transition-colors"
              >
                取消
              </button>
              <button
                type="button"
                onClick={handleCreateGroup}
                disabled={!newGroupName.trim()}
                className="inline-flex items-center gap-1.5 px-3 py-1.5 rounded-lg text-xs font-medium bg-[#0037B0] text-white hover:bg-[#1D4ED8] disabled:opacity-40 disabled:cursor-not-allowed transition-colors"
              >
                <Icons.Folder className="w-3.5 h-3.5" />
                创建分组并进入
              </button>
            </div>
          </div>
        </div>
      )}

      {/* Export settings modal：左侧配置，右侧实时预览 */}
      {showExportModal && (
        <div
          className="fixed inset-0 z-[60] bg-[#0F172A]/60 backdrop-blur-sm flex items-center justify-center p-4"
          onClick={(event) => {
            if (event.target === event.currentTarget) setShowExportModal(false);
          }}
        >
          <div className="w-full max-w-5xl h-[92vh] bg-white rounded-2xl shadow-2xl overflow-hidden flex flex-col">
            <div className="px-5 py-4 border-b border-[#E0E3E5] flex items-start justify-between gap-3 shrink-0">
              <div>
                <div className="flex items-center gap-2">
                  <Icons.Download className="w-4 h-4 text-[#0037B0]" />
                  <h2 className="text-sm font-semibold text-[#191C1E]">导出图表设置</h2>
                </div>
                <p className="text-[11px] text-[#8E90A0] mt-1">左侧选择版本与格式，右侧实时预览最终导出效果。</p>
              </div>
              <button
                type="button"
                onClick={() => setShowExportModal(false)}
                className="p-1.5 text-[#8E90A0] hover:text-[#191C1E] hover:bg-[#F2F4F6] rounded-md transition-colors"
              >
                <Icons.Close className="w-4 h-4" />
              </button>
            </div>

            <div className="flex-1 min-h-0 grid grid-cols-1 lg:grid-cols-[minmax(0,1fr)_380px]">
              {/* 左侧：导出配置 */}
              <div className={`p-5 space-y-4 overflow-y-auto min-h-0 scrollbar-thin scrollbar-thumb-[#C4C5D7] scrollbar-track-transparent ${exportPreviewExpanded ? 'hidden' : ''}`}>
                <div>
                  <div className="flex items-center justify-between mb-1.5">
                    <span className="block text-[11px] font-medium text-[#5C5F61]">导出内容</span>
                    <span className="text-[10px] text-[#8E90A0]">
                      {exportOptions.length > 1 ? `${exportOptions.length} 个版本可选` : '当前图表'}
                    </span>
                  </div>
                  {exportOptions.length > 1 ? (
                    <div className="max-h-40 overflow-y-auto rounded-lg border border-[#E0E3E5] divide-y divide-[#F2F4F6] scrollbar-thin scrollbar-thumb-[#C4C5D7] scrollbar-track-transparent">
                      {exportOptions.map((option) => (
                        <button
                          key={option.key}
                          type="button"
                          onClick={() => void selectExportTarget(option.key)}
                          className={`w-full text-left px-3 py-2 flex items-center gap-2 transition-colors ${
                            exportTargetKey === option.key ? 'bg-[#E8EEFF]' : 'hover:bg-[#F7F9FB]'
                          }`}
                        >
                          <span className={`w-3.5 h-3.5 rounded-full border shrink-0 ${
                            exportTargetKey === option.key ? 'border-[#0037B0] bg-[#0037B0]' : 'border-[#C4C5D7]'
                          }`} />
                          <span className="min-w-0 flex-1">
                            <span className="block text-[11px] font-medium text-[#191C1E] truncate">{option.label}</span>
                            <span className="block text-[10px] text-[#8E90A0] truncate">
                              {option.detail}
                              {option.createdAt ? <span className="ml-1 tabular-nums">· {formatVersionTime(option.createdAt)}</span> : null}
                            </span>
                          </span>
                        </button>
                      ))}
                    </div>
                  ) : (
                    <div className="rounded-lg border border-[#E0E3E5] px-3 py-2 text-[11px] text-[#5C5F61]">
                      {exportOptions[0]?.label || '当前画布'}
                      {exportOptions[0]?.detail ? <span className="text-[#8E90A0]"> · {exportOptions[0].detail}</span> : null}
                      {exportOptions[0]?.createdAt
                        ? <span className="text-[#8E90A0] tabular-nums"> · {formatVersionTime(exportOptions[0].createdAt)}</span>
                        : null}
                    </div>
                  )}
                </div>

                <label className="block">
                  <span className="block text-[11px] font-medium text-[#5C5F61] mb-1.5">导出文件名</span>
                  <div className="flex items-center rounded-lg border border-[#E0E3E5] overflow-hidden focus-within:border-[#0037B0] focus-within:ring-2 focus-within:ring-[#E8EEFF]">
                    <input
                      value={exportFileName}
                      onChange={(event) => setExportFileName(event.target.value)}
                      className="flex-1 min-w-0 px-3 py-2 text-sm text-[#191C1E] focus:outline-none"
                    />
                    <span className="px-3 py-2 text-xs text-[#8E90A0] bg-[#F2F4F6] border-l border-[#E0E3E5]">
                      {exportFormatMeta[exportFormat].ext}
                    </span>
                  </div>
                </label>

                <div>
                  <span className="block text-[11px] font-medium text-[#5C5F61] mb-1.5">导出格式</span>
                  <div className="grid grid-cols-3 gap-2">
                    {(Object.keys(exportFormatMeta) as Array<keyof typeof exportFormatMeta>).map((format) => (
                      <button
                        key={format}
                        type="button"
                        onClick={() => setExportFormat(format)}
                        className={`text-left rounded-xl border p-3 transition-colors ${
                          exportFormat === format
                            ? 'border-[#0037B0] bg-[#E8EEFF]'
                            : 'border-[#E0E3E5] bg-white hover:bg-[#F7F9FB]'
                        }`}
                      >
                        <div className="flex items-center justify-between gap-1">
                          <span className="text-xs font-semibold text-[#191C1E]">{exportFormatMeta[format].label}</span>
                          <span className="font-mono text-[10px] text-[#8E90A0]">{exportFormatMeta[format].ext}</span>
                        </div>
                        <p className="text-[10px] text-[#8E90A0] mt-1 leading-relaxed">{exportFormatMeta[format].desc}</p>
                      </button>
                    ))}
                  </div>
                </div>

                {exportFormat === 'png' && (
                  <div className="space-y-3">
                    <div className="grid grid-cols-2 gap-4">
                      <div>
                        <span className="block text-[11px] font-medium text-[#5C5F61] mb-1.5">输出清晰度</span>
                        <div className="inline-flex rounded-lg border border-[#E0E3E5] p-0.5 bg-[#F7F9FB]">
                          {[1, 2, 3, 4].map((scale) => (
                            <button
                              key={scale}
                              type="button"
                              onClick={() => setExportScale(scale)}
                              className={`px-3 py-1.5 rounded-md text-[11px] font-medium transition-colors ${
                                exportScale === scale ? 'bg-white text-[#0037B0] shadow-sm' : 'text-[#8E90A0]'
                              }`}
                            >
                              {scale}x
                            </button>
                          ))}
                        </div>
                      </div>
                      <div>
                        <span className="block text-[11px] font-medium text-[#5C5F61] mb-1.5">画布背景</span>
                        <div className="inline-flex rounded-lg border border-[#E0E3E5] p-0.5 bg-[#F7F9FB]">
                          <button
                            type="button"
                            onClick={() => setExportBackground('white')}
                            className={`px-3 py-1.5 rounded-md text-[11px] font-medium transition-colors ${exportBackground === 'white' ? 'bg-white text-[#0037B0] shadow-sm' : 'text-[#8E90A0]'}`}
                          >
                            纯白
                          </button>
                          <button
                            type="button"
                            onClick={() => setExportBackground('transparent')}
                            className={`px-3 py-1.5 rounded-md text-[11px] font-medium transition-colors ${exportBackground === 'transparent' ? 'bg-white text-[#0037B0] shadow-sm' : 'text-[#8E90A0]'}`}
                          >
                            透明
                          </button>
                        </div>
                      </div>
                    </div>
                    <div className="text-[10px] text-[#8E90A0] tabular-nums">
                      {exportOutputWidth && exportOutputHeight
                        ? `实际输出：${exportOutputWidth} × ${exportOutputHeight} px`
                        : '预览加载完成后显示实际输出尺寸'}
                    </div>
                  </div>
                )}

                {exportError && (
                  <div className="rounded-lg bg-[#FFDAD6] border border-[#FFB4AB] px-3 py-2 text-[11px] text-[#93000A]">
                    {exportError}
                  </div>
                )}
              </div>

              {/* 右侧：实时预览 */}
              <div className={`border-t lg:border-t-0 lg:border-l border-[#E0E3E5] bg-[#F7F9FB] p-4 flex flex-col min-h-0 ${exportPreviewExpanded ? 'col-span-full border-t-0' : ''}`}>
                <div className="flex items-center justify-between mb-2 shrink-0 gap-2">
                  <span className="text-[11px] font-medium text-[#5C5F61]">预览</span>
                  <div className="flex items-center gap-1.5">
                    {/* 缩放：小图看不清时放大查看（只影响观感，不影响导出分辨率） */}
                    <div className="inline-flex items-center rounded-md border border-[#E0E3E5] bg-white overflow-hidden">
                      <button
                        type="button"
                        onClick={() => setExportPreviewZoom((z) => Math.max(0.5, Math.round((z - 0.25) * 100) / 100))}
                        className="px-1.5 py-0.5 text-[11px] text-[#5C5F61] hover:bg-[#F2F4F6] transition-colors"
                        title="缩小预览"
                      >
                        −
                      </button>
                      <span className="px-1 text-[10px] text-[#8E90A0] tabular-nums w-9 text-center">
                        {Math.round(exportPreviewZoom * 100)}%
                      </span>
                      <button
                        type="button"
                        onClick={() => setExportPreviewZoom((z) => Math.min(4, Math.round((z + 0.25) * 100) / 100))}
                        className="px-1.5 py-0.5 text-[11px] text-[#5C5F61] hover:bg-[#F2F4F6] transition-colors"
                        title="放大预览"
                      >
                        +
                      </button>
                    </div>
                    <button
                      type="button"
                      onClick={() => setExportPreviewExpanded((v) => !v)}
                      className="inline-flex items-center gap-1 px-2 py-1 rounded-md text-[10px] font-medium text-[#0037B0] bg-[#E8EEFF] hover:bg-[#CAD3FF] transition-colors"
                      title={exportPreviewExpanded ? '退出放大查看' : '放大查看预览'}
                    >
                      <Icons.Maximize className="w-3 h-3" />
                      {exportPreviewExpanded ? '收起' : '放大'}
                    </button>
                    <span className="text-[10px] text-[#8E90A0]">{exportFormatMeta[exportFormat].label}</span>
                  </div>
                </div>
                <div
                  className="relative flex-1 min-h-[300px] rounded-xl border border-[#E0E3E5] overflow-auto"
                  style={exportTransparent
                    ? {
                        backgroundColor: '#FFFFFF',
                        backgroundImage: 'linear-gradient(45deg, #E6E8EA 25%, transparent 25%), linear-gradient(-45deg, #E6E8EA 25%, transparent 25%), linear-gradient(45deg, transparent 75%, #E6E8EA 75%), linear-gradient(-45deg, transparent 75%, #E6E8EA 75%)',
                        backgroundSize: '16px 16px',
                        backgroundPosition: '0 0, 0 8px, 8px -8px, -8px 0px',
                      }
                    : { backgroundColor: '#FFFFFF' }}
                >
                  {exportTargetLoading ? (
                    <div className="absolute inset-0 flex items-center justify-center gap-2 text-[11px] text-[#8E90A0]">
                      <span className="w-4 h-4 rounded-full border-2 border-[#C4C5D7] border-t-[#0037B0] animate-spin" />
                      正在加载预览...
                    </div>
                  ) : exportTargetXml ? (
                    // 放大查看：内层按 1/zoom 渲染（尺寸不变，viewer 不会重排），
                    // 再整体 scale(zoom) 放大；外层撑到 zoom 倍提供滚动范围。
                    // 导出测量用 getScreenCTM 反算到 SVG 用户坐标系，缩放不影响导出尺寸。
                    <div
                      style={{
                        width: `${exportPreviewZoom * 100}%`,
                        height: `${exportPreviewZoom * 100}%`,
                      }}
                    >
                      <div
                        style={{
                          width: `${100 / exportPreviewZoom}%`,
                          height: `${100 / exportPreviewZoom}%`,
                          transform: `scale(${exportPreviewZoom})`,
                          transformOrigin: 'top left',
                        }}
                      >
                        <DrawioViewer ref={exportViewerRef} xml={exportTargetXml} />
                      </div>
                    </div>
                  ) : (
                    <div className="absolute inset-0 flex items-center justify-center text-[11px] text-[#8E90A0]">
                      暂无可预览的图表
                    </div>
                  )}

                  <span className="absolute left-2 top-2 px-1.5 py-0.5 rounded bg-white/90 border border-[#E0E3E5] text-[10px] font-medium text-[#5C5F61] shadow-sm">
                    {exportFormat === 'png' ? `${exportScale}x` : exportFormatMeta[exportFormat].ext}
                  </span>
                  <span className="absolute right-2 top-2 px-1.5 py-0.5 rounded bg-white/90 border border-[#E0E3E5] text-[10px] text-[#5C5F61] shadow-sm max-w-[180px] truncate">
                    {selectedExportOption?.label || currentSession?.title || '当前图表'}
                  </span>
                  {exportFormat === 'png' && (
                    <span className="absolute left-2 bottom-2 px-1.5 py-0.5 rounded bg-white/90 border border-[#E0E3E5] text-[10px] text-[#5C5F61] shadow-sm">
                      {exportTransparent ? '透明背景' : '纯白背景'}
                    </span>
                  )}
                </div>
                <div className="mt-2 text-[10px] text-[#8E90A0] leading-relaxed shrink-0">
                  {exportFormat !== 'png'
                    ? '矢量 / 源文件，不受清晰度与背景设置影响'
                    : exportOutputWidth && exportOutputHeight
                      ? `导出尺寸：${exportOutputWidth} × ${exportOutputHeight} px（${exportScale}x）`
                      : '预览与导出的图表版本完全一致'}
                </div>
              </div>
            </div>

            <div className="px-5 py-3 border-t border-[#E0E3E5] bg-[#F7F9FB] flex justify-end gap-2 shrink-0">
              <button
                type="button"
                onClick={() => setShowExportModal(false)}
                className="px-3 py-1.5 rounded-lg text-xs font-medium text-[#5C5F61] hover:bg-[#E6E8EA] transition-colors"
              >
                取消
              </button>
              <button
                type="button"
                onClick={handleExport}
                disabled={isExporting || !exportTargetXml}
                className="inline-flex items-center gap-1.5 px-3 py-1.5 rounded-lg text-xs font-medium bg-[#0037B0] text-white hover:bg-[#1D4ED8] disabled:opacity-40 disabled:cursor-not-allowed transition-colors"
              >
                <Icons.Download className="w-3.5 h-3.5" />
                {isExporting ? '导出中...' : `确认导出 ${exportFormatMeta[exportFormat].label}`}
              </button>
            </div>
          </div>
        </div>
      )}

      {/* Rename Modal */}
      {isRenameModalOpen && (
        <div className="absolute inset-0 bg-slate-900/60 backdrop-blur-sm flex items-center justify-center z-50 p-6 animate-in fade-in duration-200">
            <div className="bg-white rounded-2xl shadow-2xl w-full max-w-md overflow-hidden animate-in zoom-in-95 duration-200 border border-white/20">
                <div className="px-6 py-4 border-b border-slate-100 bg-slate-50/50 flex justify-between items-center">
                    <h2 className="text-lg font-bold text-slate-800">Rename Session</h2>
                    <button 
                        onClick={() => setIsRenameModalOpen(false)}
                        className="p-1 text-slate-400 hover:text-slate-600 hover:bg-slate-100 rounded-full transition-colors"
                    >
                        <Icons.Close className="w-5 h-5" />
                    </button>
                </div>
                
                <div className="p-6">
                    <label className="block text-sm font-medium text-slate-700 mb-2">
                        Session Name
                    </label>
                    <input 
                        type="text" 
                        value={newSessionTitle}
                        onChange={(e) => setNewSessionTitle(e.target.value)}
                        onKeyDown={(e) => e.key === 'Enter' && handleRenameSave()}
                        className="w-full px-4 py-2 border border-slate-300 rounded-lg focus:ring-2 focus:ring-indigo-500 focus:border-indigo-500 outline-none transition-all"
                        placeholder="Enter new name"
                        autoFocus
                    />
                </div>
                
                <div className="px-6 py-4 border-t border-slate-100 bg-slate-50/50 flex justify-end gap-3">
                   <button 
                        onClick={() => setIsRenameModalOpen(false)}
                        className="px-4 py-2 text-slate-600 font-medium hover:bg-slate-100 rounded-lg transition-colors text-sm"
                    >
                        Cancel
                    </button>
                    <button 
                        onClick={handleRenameSave}
                        className="px-4 py-2 bg-indigo-600 text-white font-medium rounded-lg hover:bg-indigo-700 shadow-lg shadow-indigo-200 hover:shadow-indigo-300 transition-all text-sm"
                    >
                        Save Changes
                    </button>
                </div>
            </div>
        </div>
      )}
      {/* Custom Models Settings Modal */}
      {showApiConfig && (
        <div className="fixed inset-0 bg-slate-900/60 backdrop-blur-sm flex items-center justify-center z-50 p-6 animate-in fade-in duration-200">
            <div className="bg-white rounded-2xl shadow-2xl w-full max-w-2xl overflow-hidden animate-in zoom-in-95 duration-200 border border-white/20 flex flex-col max-h-[90vh]">
                <div className="px-6 py-4 border-b border-slate-100 bg-slate-50/50 flex justify-between items-center shrink-0">
                    <div className="flex items-center gap-2.5">
                      <div className="p-1.5 bg-indigo-50 rounded-lg">
                        <Icons.Sparkles className="w-4 h-4 text-indigo-500" />
                      </div>
                      <h2 className="text-base font-bold text-slate-800">自定义模型配置</h2>
                    </div>
                    <button
                        onClick={() => {
                          setShowApiConfig(false);
                          setEditingModel(null);
                        }}
                        className="p-1.5 text-slate-400 hover:text-slate-600 hover:bg-slate-100 rounded-lg transition-colors"
                    >
                        <Icons.Close className="w-4 h-4" />
                    </button>
                </div>
                <div className="px-6 py-2 bg-indigo-50/60 border-b border-indigo-100 text-[11px] leading-relaxed text-slate-600 shrink-0">
                  {ownerUserType === 'official'
                    ? '已登录账号：模型配置会保存到云端数据库，换设备登录也能恢复。'
                    : '游客模式：模型配置仅保存在当前浏览器本地，不会上传云端；登录后会自动同步到账号。'}
                </div>
                
                <div className="flex flex-1 overflow-hidden">
                    {/* List of Models */}
                    <div className="w-1/3 border-r border-slate-100 bg-slate-50 flex flex-col">
                        <div className="p-3">
                            <button 
                                onClick={handleAddNewModel}
                                className="w-full flex items-center justify-center gap-2 py-2 bg-white border border-indigo-200 text-indigo-600 rounded-lg hover:bg-indigo-50 transition-colors shadow-sm text-sm font-medium"
                            >
                                <Icons.Plus className="w-4 h-4" /> 添加模型
                            </button>
                        </div>
                        <div className="flex-1 overflow-y-auto p-3 space-y-2">
                            {customModels.map(model => (
                                <div 
                                    key={model.id}
                                    onClick={() => setEditingModel(model)}
                                    className={`p-3 rounded-xl border cursor-pointer transition-all ${editingModel?.id === model.id ? 'bg-indigo-50 border-indigo-200 shadow-sm ring-1 ring-indigo-100' : 'bg-white border-slate-200 hover:border-indigo-100 hover:shadow-sm'}`}
                                >
                                    <div className="flex items-center justify-between mb-1">
                                        <div className="font-semibold text-sm text-slate-800 truncate pr-2">{model.name}</div>
                                        <div className="flex items-center gap-1 shrink-0">
                                            {/* Toggle Switch */}
                                            <button 
                                                onClick={(e) => {
                                                    e.stopPropagation();
                                                    const newModels = customModels.map(m => m.id === model.id ? {...m, enabled: !m.enabled} : m);
                                                    saveCustomModels(newModels);
                                                    if (!(!model.enabled) && selectedCustomModelId === model.id) {
                                                        setSelectedCustomModelId('default');
                                                    }
                                                }}
                                                className={`relative inline-flex h-4 w-7 items-center rounded-full transition-colors focus:outline-none ${model.enabled ? 'bg-indigo-500' : 'bg-slate-300'}`}
                                            >
                                                <span className={`inline-block h-3 w-3 transform rounded-full bg-white transition-transform ${model.enabled ? 'translate-x-3.5' : 'translate-x-0.5'}`} />
                                            </button>
                                            <button onClick={(e) => { e.stopPropagation(); handleDeleteModel(model.id); }} className="text-slate-400 hover:text-red-500 ml-1">
                                                <Icons.Trash className="w-3.5 h-3.5" />
                                            </button>
                                        </div>
                                    </div>
                                    <div className="text-[10px] text-slate-500 truncate">{model.model}</div>
                                </div>
                            ))}
                            {customModels.length === 0 && (
                                <div className="text-center text-xs text-slate-400 py-6">
                                    暂无自定义模型<br/>点击上方按钮添加
                                </div>
                            )}
                        </div>
                    </div>

                    {/* Edit Form */}
                    <div className="flex-1 p-6 overflow-y-auto bg-white">
                        {editingModel ? (
                            <div className="space-y-4 animate-in fade-in duration-200">
                                <div>
                                    <label className="block text-xs font-medium text-slate-700 mb-1">展示名称</label>
                                    <input type="text" value={editingModel.name} onChange={e => setEditingModel({...editingModel, name: e.target.value})} className="w-full px-3 py-2 text-sm border border-slate-300 rounded-lg focus:ring-2 focus:ring-indigo-500 focus:border-indigo-500 outline-none transition-all" placeholder="例如：我的GPT-4o" />
                                </div>
                                <div>
                                    <label className="block text-xs font-medium text-slate-700 mb-1">模型名称 (Model)</label>
                                    <input type="text" value={editingModel.model} onChange={e => setEditingModel({...editingModel, model: e.target.value})} className="w-full px-3 py-2 text-sm border border-slate-300 rounded-lg focus:ring-2 focus:ring-indigo-500 focus:border-indigo-500 outline-none transition-all" placeholder="例如：gpt-4o" />
                                </div>
                                <div>
                                    <label className="block text-xs font-medium text-slate-700 mb-1">Base URL</label>
                                    <input type="text" value={editingModel.baseUrl} onChange={e => setEditingModel({...editingModel, baseUrl: e.target.value})} className="w-full px-3 py-2 text-sm border border-slate-300 rounded-lg focus:ring-2 focus:ring-indigo-500 focus:border-indigo-500 outline-none transition-all" placeholder="例如：https://api.openai.com" />
                                </div>
                                <div>
                                    <label className="block text-xs font-medium text-slate-700 mb-1">API Key</label>
                                    <input type="password" value={editingModel.apiKey} onChange={e => setEditingModel({...editingModel, apiKey: e.target.value})} className="w-full px-3 py-2 text-sm border border-slate-300 rounded-lg focus:ring-2 focus:ring-indigo-500 focus:border-indigo-500 outline-none transition-all" placeholder="sk-..." />
                                </div>
                                <div>
                                    <label className="block text-xs font-medium text-slate-700 mb-1">Completions Path (可选)</label>
                                    <input type="text" value={editingModel.completionsPath} onChange={e => setEditingModel({...editingModel, completionsPath: e.target.value})} className="w-full px-3 py-2 text-sm border border-slate-300 rounded-lg focus:ring-2 focus:ring-indigo-500 focus:border-indigo-500 outline-none transition-all" placeholder="默认为 v1/chat/completions" />
                                </div>
                                <div className="pt-2 flex justify-end">
                                    <button onClick={handleSaveEditingModel} className="px-6 py-2 bg-indigo-600 text-white font-medium rounded-lg hover:bg-indigo-700 shadow-sm transition-all text-sm">
                                        保存配置
                                    </button>
                                </div>
                            </div>
                        ) : (
                            <div className="h-full flex flex-col items-center justify-center text-slate-400">
                                <Icons.Sparkles className="w-12 h-12 mb-3 opacity-20" />
                                <p className="text-sm">选择左侧模型进行编辑，或点击添加</p>
                            </div>
                        )}
                    </div>
                </div>
            </div>
        </div>
      )}
    </div>
  );
}
