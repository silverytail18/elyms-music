# AGENTS.md — Elyms Music

- 项目：Elyms Music，自研 Android QQ 音乐播放器，银拾自用优先，主力测试机 REDMI K80。
- 沟通语言：中文。仓库自 2026-12-21 起按银拾决定改为公开（此前为私有）；公开不改变下列任何红线，凭据/密钥类内容永远不进仓库。
- 定版口径以根目录 `DECISION.md` 为准：不做音质摸底、默认按加密下发最坏情况设计、解密层首版必备且不自研、基础功能可靠性优先。
- 红线：不提交任何凭据、Cookie、musickey、密钥、签名文件；不提交任何音频/解密后媒体文件；不绕会员、不绕地区、不获取账号权益外的内容。
- 设计方案尚未定稿：在银拾明确批准前，不新增设计/实现文档、不初始化 Android 工程、不写业务代码。
- 构建统一走 GitHub Actions（单测 + assembleDebug、Secrets 签名、tag 发 Release），不在助手 VM / 服务器跑 Gradle；Actions 工作流随工程初始化一并落地，工程未建前不提前加。签名 Secrets 已备齐（`ANDROID_KEYSTORE_BASE64` / `ANDROID_KEYSTORE_PASSWORD` / `ANDROID_KEY_ALIAS` / `ANDROID_KEY_PASSWORD`，别名 `elyms-music`），工作流直接引用这些名字，不要另建或改名；keystore 原件只在仓库外备份，严禁提交进仓库。
- 参考项目（YAQMC 等）只读参考，注意各自许可证，不要整段复制其 UI 或受 AGPL 约束的代码。
