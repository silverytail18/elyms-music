## 件 5

### 根因与证据

REDMI K80 上的 0.2.0（code 2）实报扫码页无法截屏。基线 `ad11fb2` 的 `app/src/main/kotlin/my/elyms/music/LoginActivity.kt:36` 在 `onCreate` 中调用 `window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)`。该标志作用于整个窗口，后续显示的 `QrLoginScreen` 也受限制。

### 改动文件与取舍

按银拾要求，`LoginActivity.kt` 删除上述调用和 `WindowManager` 导入。即使最初意在保护 WebView 内的凭据输入，窗口级限制也会阻止截取二维码。本轮直接移除，不按页面分段切换。登录流程、WebView 清理及清单中的非导出和最近任务排除设置保持不变。

### 新增测试与本地自查

`.github/workflows/android.yml` 在 `verify` 检出源码后用 awk 检查 `LoginActivity.kt`，出现 `FLAG_SECURE` 即报告文件和行号并使构建失败。本地解析 YAML 并执行该步骤，修复后退出码为 0，输入基线源码时命中第 36 行并返回 1，文件缺失时返回 2。已比对 Kotlin 源码，仅删除上述两行，无剩余 `WindowManager` 引用。`git diff --check` 通过。本机未运行 Gradle，编译与全量单测待协调者通过 GitHub Actions 验证。

### 残留风险

整个登录窗口均可被截屏或录屏，画面可能包含有效二维码或敏感输入。源码检查只覆盖该文件中的字面标志名，注释提及也会触发，无法检测其他位置间接设置的窗口标志。仍需在 K80 真机复验二维码截屏。
