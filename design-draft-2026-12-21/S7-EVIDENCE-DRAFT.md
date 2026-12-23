# S7 发布候选证据包（草稿）— E7 / T22 发布候选演练

> 签收门 S7（DIVISION-FINAL §3）。本包为**演练级**证据：正式发版（打 tag / 发 Release）未做，等银拾发话。

## 一、演练结论（已验，CI 层）
- 触发：协调者以 `gh workflow run android.yml --ref impl/e7-release` 发起 workflow_dispatch。
- Run **51254051951**（sha 72ec5cb）：**completed success**——verify success、candidate success、**sign success**、publish skipped（按工作流口径，publish 仅 tag push 触发）。
- 签名断言：sign 作业 "Verify signer and record signed APK digest" 步以 apksigner 提取签名证书 SHA-256 并与工作流 `CERT_SHA256` 比对通过；指纹 `30:46:A8:64:A7:21:46:6B:5A:51:78:90:F3:7A:D8:F8:B2:85:08:3F:4A:E1:20:4B:55:82:C6:7D:70:56:9E:7B`，与仓库既有记录（android.yml 与签名备份口径）一致；签名别名 elyms-music。
- 制品（工作流既有配置）：unsigned-apk（10,146,919 B）、signed-apk（10,169,988 B）、debug-apk（12,402,524 B，verify 作业既有上传）。未新增任何含 .so 的公开调试制品上传配置；signed-apk 为签名作业既有产物口径，保留期从工作流配置。
- **未打 tag、未发 Release**（git tag 与 GitHub Release 均无新增）。

## 二、发布候选说明（随演练产出）
- 版本：versionName `0.1.0` / versionCode `1`（包名 `my.elyms.music`，minSdk 29 / targetSdk 35）。
- 变更摘要（相对 main 的 E6 合入点）：E7 全量——T19 设置/关于（后端契约 + 设置页）、T20 生产装配（启动宿主、同代组合根、历史重播生产接线、合成端到端回归）、实名登录与授权传输装配（扫码主线、落盘封存、候选显式确认、冷启代次隔离）、搜索页 UI 与同代起播接线、T21 真机自查清单定稿。整 App 许可证 GPL-3.0-or-later。
- 已知未验项（与 S6 第二节一致）：第 1/3/4/5/22/23/26/27 项全部真机/真实账号项 + 第 17 项 S0 形式签收；另 OAuth WebView 登录一路未接（顺延）、明确权益下整曲与加密 SQ 选档可达性未证（单列跟踪）——详见 OPEN-ISSUES E7 回写（第 30/31 项）。

## 三、发版前置（待银拾）
1. 按 T21 清单完成 K80 统一验并回填结果；
2. 银拾确认后才打 `v0.1.0` tag 触发 publish 发 Release；
3. OAuth 补单与选档可达性按 OPEN-ISSUES 第 30/31 项后续排期，不阻断本次候选口径（扫码一路已装配、待真机验）。
