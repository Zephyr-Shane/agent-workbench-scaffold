# ADR-004: 资产模型：CAS + 元数据 + 版本

- 状态：已定
- 日期：2026-12-05
- 阶段：P2
- 关联：INV-05、INV-06、任务 P2-06/P3-10
- 取代：无

## 背景

现在 `platform_asset` 把 XML 内容和元数据放在一张表，`asset/list` 一次返回最多 50 条完整 XML。会话多了以后列表接口会被大字段拖死，也无法做去重、版本回滚和内容校验。

## 决策

**内容与元数据分离**：

```
artifact（元数据）
  id, workspace_id, conversation_id, turn_id,
  type, version, parent_artifact_id,
  content_hash, blob_key, size, mime,
  status, created_at

blob（内容，内容寻址）
  key = sha256(content)
  本地: data/blobs/{hash[0:2]}/{hash}
  生产: S3 / MinIO / OSS
```

- 相同内容只存一份（CAS 去重）。
- `parent_artifact_id` 形成版本 DAG，支持回滚和 diff。
- `artifact.type` 与场景解耦，由场景包注册 `Validator` 和 `Renderer`。

## 理由

- 列表查询只读元数据，快。
- 大内容不经过 MySQL。
- 天然支持版本、回滚、去重。
- 存储层可替换（本地 → 对象存储）。

## 后果

### 正面

- `asset/list` 从 MB 级降到 KB 级。
- 同一份 XML 多轮引用不重复存储。
- 可以做「回滚到 v2」和版本对比。

### 负面 / 代价

- 需要处理 blob 生命周期和 GC。
- 本地 FS 多实例部署需要共享存储。
- 删除会话时要级联清理无主 blob。

### 迁移成本

- 旧 `platform_asset` 数据迁移脚本：内容写 blob，元数据写新表。
- 迁移期双读，校验一致后切换。

## 替代方案

| 方案 | 优点 | 缺点 |
|---|---|---|
| DB blob | 简单 | 列表慢、无法去重 |
| 文件系统 + 元数据 | 简单、快 | 多实例需共享盘 |
| 对象存储 + 元数据 | 生产标准 | 本地开发需 mock |
| CAS + 元数据 + 版本 | 去重、版本、可迁移 | 设计稍复杂 |

## 验证方式

- 同一内容写两次，blob 只存一份。
- 版本回滚后，`artifact.final` 指向正确版本。
- `asset/list` 响应大小 < 100KB（不含内容）。

## 备注

`blob_key` 不暴露给前端；下载走 `GET /artifacts/{id}/content` 或预签名 URL。
