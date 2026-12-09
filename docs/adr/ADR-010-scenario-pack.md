# ADR-010: 场景包契约 ScenarioPack

- 状态：已定
- 日期：2026-12-05
- 阶段：P5/P6
- 关联：INV-06、INV-08、任务 P5-02/P5-03/P6-01
- 取代：无

## 背景

现在新增一个场景要改 Controller、改前端页面、改数据库。YAML 只解决了 Agent 定义，没有解决「场景作为一个产品能力」的打包问题。

## 决策

定义 `ScenarioPack` 契约，一个场景 = 一个目录：

```
packs/drawio/
  pack.yaml          # id、名称、能力、依赖、默认状态
  agent.yml          # 复用现有 Agent 装配
  prompts/
  skills/
  validator/         # 产物校验
  renderer/          # 前端渲染组件（可选）
  eval/              # 评测集
```

接口：

```java
public interface ScenarioPack {
    String id();
    AgentDefinition definition();
    ArtifactValidator validator();
    Optional<ArtifactRenderer> renderer();
    List<EvalCase> evalCases();
    Map<String, Object> defaultState();
}
```

- `PackRegistry` 启动时扫描并注册。
- 平台内核只依赖接口，不依赖具体 pack。
- pack 之间不得互相依赖。

## 理由

- 新增场景只加目录，不改内核。
- 校验、渲染、评测归场景，平台只管存储和生命周期。
- 便于开源：社区可以贡献 pack。

## 后果

### 正面

- 扩展成本从「改多个模块」降到「加一个目录」。
- 内核边界清晰。
- 可以独立发布/测试 pack。

### 负面 / 代价

- 需要设计好契约，避免频繁破坏兼容。
- 前端动态加载 renderer 需要约定。
- pack 质量参差不齐，需要评测门槛。

## 替代方案

| 方案 | 优点 | 缺点 |
|---|---|---|
| 继续用 YAML + 改代码 | 灵活 | 无法复用 |
| 通用工作流 DSL | 表达力强 | 过度设计、学习成本高 |
| ScenarioPack 契约 | 平衡 | 需要治理 |

## 验证方式

- `packs/hello` 能被注册并跑通。
- Phase 6：PPT 迁移时内核 diff 为 0（或仅修抽象并回写 ADR）。
- 新增 pack 不需要改 Controller / 前端主框架。

## 备注

`pack.yaml` 的 schema 在 P7-01 固化；在此之前允许小步调整，但每次调整要更新本 ADR。
