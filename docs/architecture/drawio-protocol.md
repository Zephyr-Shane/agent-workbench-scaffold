# DrawIO 语义图协议（P3-05）

> 目标：模型只描述「有哪些节点、谁连谁」，坐标与 XML 由服务端生成。
> 关联：ADR-003（事件驱动）、INV-06（渲染前必须校验）。

## 1. 设计原则

| 项 | 模型负责 | 服务端负责 |
|---|---|---|
| 结构 | 节点、连线、标签、形状语义 | — |
| 坐标 | 不输出 | 确定性分层布局 |
| XML | 不输出 | `DrawioXmlWriter` |
| 校验 | — | 非空、悬空边、自环、重复、数量上限 |
| 版本 | — | 每个 turn 一个 `artifact` 版本 |

原因：让 LLM 直接生成 XML 会持续产生截断、标签不闭合、坐标重叠；把「语义」和「渲染」拆开后，模型错误可以被稳定拦截，渲染结果可复现。

## 2. 逐行 JSON 协议

模型输出必须是一行一个 JSON，JSON 之间用换行分隔，不允许其它文字。

### 节点

```json
{"type":"node","id":"2","label":"开始","shape":"ellipse"}
```

- `id`：必填，唯一，不能是 `0` / `1`（Draw.io 保留）。
- `label`：节点文本，可为空。
- `shape`：可选，支持 `rounded`（默认）、`rect`、`diamond`、`ellipse`、`cylinder`、`note`。

### 连线

```json
{"type":"edge","id":"e1","from":"2","to":"3","label":"提交"}
```

- `from` / `to`：必填，必须指向已声明节点。
- `id`：可选，缺省为 `e-<from>-<to>`。
- 同一 `(from,to,label)` 只保留一条。

### 结束

```json
{"type":"done"}
```

遇到 `done`、空行、代码围栏、非 JSON 文本时停止解析该行。

### 澄清

```json
{"type":"user","content":"请补充图表的业务范围"}
```

不产生图产物，run 正常结束；前端应把 `content` 作为对话消息展示。

## 3. 兼容旧协议

P3 之前模型输出 `drawio_node` / `drawio_edge`，其中带 `xml` 与坐标。解析器仍然接受：

- 从 `id` / `label` 取语义；`label` 缺失时从 `xml` 的 `value='...'` 提取。
- 从 `xml` 的 style 推断 `diamond` / `ellipse` / `cylinder` / `note`。
- **丢弃** `xml` 中的坐标、尺寸与样式；统一重新布局。

因此旧 prompt 不会导致解析失败，但新 prompt 的输出更小、更稳定。P4 会移除旧协议兼容。

## 4. 校验规则与错误码

| 错误码 | 条件 |
|---|---|
| `EMPTY_GRAPH` | 没有解析到任何节点 |
| `TOO_MANY_NODES` | 节点数 > 200 |
| `TOO_MANY_EDGES` | 连线数 > 500 |
| `BLANK_NODE_ID` | 节点 id 为空 |
| `RESERVED_NODE_ID` | 节点 id 为 `0` 或 `1` |
| `LABEL_TOO_LONG` | 标签长度 > 500 |
| `DANGLING_EDGE` | 连线端点不存在 |
| `SELF_LOOP` | 起点等于终点 |

校验失败时 run 进入 `FAILED`，不会写入格式错误的 artifact。

## 5. 布局

`DiagramLayout` 使用最长路径分层：

1. 计算入度，入度为 0 的节点为第 0 层。
2. 按拓扑顺序把后继放到 `当前层 + 1`，取最大值。
3. 环上的节点统一放到最后一层，避免死循环。
4. 同一层内按首次出现顺序纵向排列。

固定参数：

- 原点 `(80, 80)`；列间距 `280`；行间距 `140`。
- 节点默认 `160 x 70`。

同一输入必然得到同一坐标，因此 XML 可直接做内容 hash 与版本比较。

## 6. 事件与产物

DrawIO 运行经过 `DrawioRuntime` 包装：

```text
ADK events
  └─ text.delta（累积）
  └─ tool.call / tool.result / usage / state.delta（透传）
  └─ 完成
       ├─ 解析 + 校验 + 布局 + 写 XML
       ├─ artifact.created   { type: drawio_xml, content, nodeCount, edgeCount }
       ├─ state.delta        { graph: { nodes, edges, nodeCount, edgeCount } }
       └─ run.completed
```

`state.delta.graph` 是 L2 会话状态的输入（ADR-007）：只含 `id/label/shape` 与 `from/to/label`，
**不含 XML 与坐标**，下一轮对话由 `ContextBuilder` 渲染成一行摘要注入，避免整份 XML 进上下文。

平台 `RunService` 把 `artifact.created.content` 写入 CAS，事件里只保留 `artifactId/contentHash/version/size`。因此：

- 事件日志可重放，不重复存大文本。
- 同一会话每轮生成一个新 `version`，`parent_artifact_id` 指向上一个版本。
- 相同内容自动去重（同一 `blob_key`），版本仍递增。

## 7. 前端约定

- 消费 `text.delta` 做逐字展示。
- `artifact.created` 到达后再加载 `/artifacts/{id}/content` 渲染画布。
- 刷新或断线时用 `fromSeq` / `Last-Event-ID` 续传，不重新请求模型。
- 不再逐行解析 `drawio_node`，也不再在前端拼 XML。
