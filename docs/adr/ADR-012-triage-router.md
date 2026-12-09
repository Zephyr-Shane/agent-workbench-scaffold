# ADR-012: 入口分诊（Triage Router）

- 状态：已定
- 日期：2026-12-07
- 阶段：P4.5
- 关联：ADR-002、ADR-010、INV-06、INV-08
- 取代：无（取代原 `agent_analyst → agent_drawer → agent_reviewer` 串行流水线）

## 背景

原 DrawIO 链路是固定串行工作流：

```
agent_analyst → agent_drawer → agent_reviewer
```

这个结构有两个结构性问题：

1. **问答也要跑完整条绘图流水线。** 用户问「Spring Cloud 和 Dubbo 有什么区别」时，
   analyst 先用 JSON 包一层 `{"type":"chat"}`，drawer / reviewer 再把这段 JSON 原样透传。
   一次知识问答实际发生 3 次模型调用，且回答质量依赖后两个 agent「不要乱改」。
2. **意图判断被埋在流水线第一步。** analyst 同时承担「判断意图」和「整理绘图需求」，
   两件事耦合，导致「绘图意图下不能输出方案说明」这种规则只能靠提示词修补，
   模型一旦口头答应（「好的，我来画…」）就会既没有正文也没有图。

P4.5 的目标是让入口先分诊：**问答直接答，绘图才进入流水线**。

## 决策

### 1. 图拓扑

```
agent_router (LlmAgent, root)
  └── sequential_draw_process (SequentialAgent)
        ├── agent_drawer   (LlmAgent)
        └── agent_reviewer (LlmAgent)
```

- `agent_router` 是 ADK 的 root agent，带 `sub-agents: [sequential_draw_process]`。
- 子智能体非空 → ADK 的 `LlmAgent` 自动走 `AutoFlow`，自动注入 `transfer_to_agent` 工具，
  并由模型决定是否转移。
- 绘图请求：模型调用 `transfer_to_agent(agent_name="sequential_draw_process")`，
  ADK 在持久化转移事件后运行目标 agent。
- 问答 / 闲聊 / 追问：模型直接输出纯文本，不转移、不进入流水线。
- **去掉 `agent_analyst`**：绘图需求整理并入 `agent_drawer` 的指令，让它直接读取对话上下文。

### 2. 装配顺序（由 ADK 语义决定）

`BaseAgent` 在构造时就把 `subAgent.parentAgent(this)` 绑定好，`subAgents` 是 `ImmutableList`。
而 `agent_router` 的子节点是一个工作流，工作流只有在 `agent-workflows` 全部装配完才存在。
因此顺序必须是：

```
ChatModelNode → AgentNode（普通 agent）→ AgentWorkflowNode（工作流）
              → RootAgentNode（构建带 sub-agents 的入口 agent）→ RunnerNode
```

- `AgentNode` 跳过带 `sub-agents` 的 agent。
- `RootAgentNode` 在工作流就绪后统一构建入口 agent 并写入 `agentGroup`。
- `runner.agent-name` 从 `sequential_draw_process` 改为 `agent_router`。

约束：带 `sub-agents` 的 agent 不能再被 `agent-workflows` 引用，否则工作流会拿到缺少子节点的半成品。

### 3. 工具执行权必须回到 ADK

这是本 ADR 最关键的技术约束。

现状：MCP / 技能工具是挂在 **Spring AI ChatModel** 上的 `ToolCallback`，由 Spring AI 自己执行
（`internalToolExecutionEnabled` 默认 `true`）并二次请求模型。ADK 只能拿到最终文本。

问题：`transfer_to_agent` 是 **ADK 工具**。它要在 `ToolContext.eventActions()` 上写入转移动作，
依赖 `InvocationContext`。如果交给 Spring AI 内部执行，`ToolContext` 为空，转移必然失败。

因此入口 agent 使用独立的 `routerChatModel`：

- `internalToolExecutionEnabled(false)`：Spring AI 只把工具声明发给模型，不执行；
- MCP / 技能工具用 `ToolConverter` 转成 ADK 工具挂到 `LlmAgent` 上；
- 普通子 agent 继续用原来的 `chatModel`，零行为变化。

### 4. 确定性兜底（RouterGuard）

模型偶尔会「口头答应」却不调用工具，例如直接回「好的，我来画一个登录流程图」。
这种轮次既没有正文、也没有图。`RouterGuard` 作为 `afterModelCallback`：

- 只处理最终聚合事件（跳过 `partial` 分片）；
- 已有任何工具调用时一律不干预；
- 仅当文本命中保守的「绘图承诺」短语（「我来画 / 开始绘制 / 已为你生成…」）时，
  替换为一次合成的 `transfer_to_agent` 调用；
- 子智能体多于一个时不启用（无法确定转给谁，宁可少画也不转错）。

「什么是流程图」这类知识问答不会命中承诺短语，因此不会被误转。

### 5. 对 ScenarioPack 契约的约束：拓扑无关

ADR-010 的 `ScenarioPack` 契约 **不得** 假定「入口一定是一个固定串行工作流」。
它必须能表达：

- 根节点是一个 `LlmAgent`（可带 `sub-agents`）；
- 子节点可以是另一个 `LlmAgent`、工作流或未来新增的 agent 类型；
- 运行时只依赖「根 agent + agentGroup」这一通用结构，不对 `agent_analyst` 等具体名字做特殊分支。

P4.5 的验收标准之一就是：P5 用 `ScenarioPack` 表达该拓扑时不需要为 router 加特殊分支。

### 6. 依赖约束：spring-ai 锁定 1.1.x，结构化输出不可用

**这是 P4.5 落地时踩到的真实运行期故障，必须记录。**

`google-adk-spring-ai:1.14.0` 是按 **spring-ai 2.0.1** 编译的。升级 spring-ai 到 2.0.1 的实测代价：

| 依赖 | spring-ai 2.0.1 要求 | 本工程当前 |
|---|---|---|
| spring-messaging | 7.0.9 | 6.2.3 |
| jackson-databind | 3.1.5（`tools.jackson.*`） | 2.18.2（`com.fasterxml.*`） |
| jsonschema-generator | 5.0.0（同样依赖 Jackson 3） | 4.38.0 |

在 Boot 3.4.3 的 classpath 上实测 2.0.1 会连续抛
`NoClassDefFoundError: tools/jackson/core/JacksonException`、
`NoClassDefFoundError: ...jsonschema/module/jackson/JacksonSchemaModule`、
`NoSuchMethodError: ...SchemaGeneratorConfigBuilder.getObjectMapper()`。
**升 2.0.1 等于 Spring Boot 4 + Framework 7 + Jackson 3 全量迁移**，不在 P4.5 范围内。

因此本工程固定 spring-ai **1.1.8**，并确认它对 P4.5 的两条关键路径都成立：

- `functionResponse` → `ToolResponseMessage`（`transfer_to_agent` 回传）正常；
- router 的 `internalToolExecutionEnabled=false` 在 `OpenAiChatModel.buildRequestPrompt`
  merge 之后由源码显式回填（`mergeOption(runtime, defaults)`），实测最终值仍为 `false`，
  **ADK 能拿到工具执行权**。

唯一缺口：1.1.8 的 `StructuredOutputChatOptions` **没有**嵌套 `Builder`，而 ADK 引用的是
`StructuredOutputChatOptions$Builder`。该分支只在请求带
`responseSchema` / `responseJsonSchema` 时触发；当前 DrawIO 链路零处配置，走不到。

**护栏**：`MyMessageConverter` 在两个 `toLlmPrompt` 重载入口处调用
`assertNoStructuredOutput`，一旦检测到 schema 就抛
`UnsupportedOperationException` 并说明需要 2.0.1+。这样将来有人启用结构化输出，
得到的是可读错误而不是链接期的 `NoSuchMethodError`。回归见
`AdkSpringAiLinkageTest`（4 例）。

**升级 ADK 时必须回归的点**：`AdkSpringAiLinkageTest` 全绿 + 上述 merge 语义未变。

## 理由

- **问答成本从 3 次模型调用降到 1 次**，且不再受绘图指令污染。
- **意图判断回到它该在的地方**：入口只做路由，绘图流水线只做绘图。
- **转移由框架负责**，不再依赖「analyst 输出什么 JSON、下游是否透传」这类脆弱契约。
- **兜底是确定性的**，把「模型忘调工具」这种概率性失败收敛成可预期行为。

## 后果

### 正面

- 知识问答只调用一次模型，回答不被内部绘图分析污染。
- 绘图节点/连线数与 P4 基线一致（drawer + reviewer 不变）。
- 拓扑成为数据（YAML），为 ScenarioPack 的拓扑无关契约铺路。

### 负面 / 代价

- 入口 agent 必须使用关闭内部工具执行的模型；工具挂载方式与其他 agent 不同，
  需要 `RootAgentNode` 单独装配。
- 依赖 ADK 1.14 的 `AutoFlow` / `AgentTransfer` 语义；升级 ADK 时需要回归。
- 转移事件会多一次模型调用（router 判定 + 流水线执行），但问答路径显著变短。

## 替代方案

| 方案 | 优点 | 缺点 |
|---|---|---|
| 继续 analyst 前置判断 | 改动最小 | 问答仍走 3 次调用，意图与绘图耦合 |
| 后端规则预判意图，再选 runner | 确定性强 | 自然语言意图判断质量差，维护规则成本高 |
| ADK root + transfer（本方案） | 框架原生、问答 1 次调用 | 需处理工具执行权与装配顺序 |

## 验证方式

- 知识问答：一次调用返回，正文不出现节点/连线或内部绘图分析。
- 绘图：节点数、连线数与 P4 基线一致。
- 误路由率 < 5%（离线路由评测 + 人工回归）。
- 旧链路 `/api/v1/agent/chat_stream` 与内核链路都通过。
- `RouterGuardTest` 覆盖：承诺转交、问答不动、分片不动、已有工具调用不动。
- `RoutingEvalTest` 覆盖录制输出下的路由判定正确率。
- `AdkSpringAiLinkageTest` 覆盖 spring-ai 1.1.8 的链接路径，并验证结构化输出护栏。
- P5 能用 `ScenarioPack` 表达该拓扑且无 router 特殊分支。

## 备注

`RouterGuard` 的承诺短语表是保守白名单，后续可由 live 评测数据补充；
但新增短语必须同步补 `routing-cases.json`，避免兜底退化成「见画就转」。
