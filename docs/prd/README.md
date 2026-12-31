# 需求 PRD（极简规则）

本目录只放**较大新功能或跨端改造**的一页需求；小改动与修 Bug 不用写 PRD，直接开发并在同提交更新对应 `docs/features/0*.md`。

## 目录即状态

- **进行中 / 待做**：放 `docs/prd/YYYY-MM-DD-<主题>.md`（复制 [模板](_TEMPLATE.md) 起草）。
- **已完成**：功能合并时，AI 自动把生效规则合回对应 [功能规格](../features/README.md)（涉及拓扑或硬约束时同步更新 [系统架构](../ARCHITECTURE.md)），并把该文件 `git mv` 移入 `docs/prd/archive/`。

## 约束

- AI 开发时**默认不主动读取 `docs/prd/archive/`**，避免上下文膨胀。
- 严禁在 PRD 中写入真实密钥、线上凭据或私密文件路径。
