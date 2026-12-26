## 件 2

**根因与证据**　基线 `ad11fb2` 的 `MainActivity` 已声明 `MAIN` 和 `LAUNCHER`，但 `<application>` 缺少 `android:icon` 和 `android:roundIcon`。`git ls-tree -r --name-only ad11fb2 app/src/main/res` 无输出，应用未提供桌面图标资源。

**改动文件**（相对 `app/src/main/`）

- `AndroidManifest.xml` 将 `android:icon` 和 `android:roundIcon` 均设为 `@mipmap/ic_launcher`。
- `res/mipmap-anydpi-v26/ic_launcher.xml` 使用 `@color/ic_launcher_paper` 背景和 `@drawable/ic_launcher_foreground` 前景，由启动器按形状裁切。
- `res/drawable/ic_launcher_foreground.xml` 在 108 dp 画布中央绘制直径 56 dp 的墨色圆盘与宣白播放三角。`res/values/colors.xml` 定义宣白 `#F5F2EC` 和深墨 `#191715`。
- `res/mipmap-anydpi/ic_launcher.xml` 提供同名 48 dp 矢量兜底，供 API 21–25 使用。当前 `minSdk = 29`，安装范围内使用自适应版本。

**新增测试与本地自查**　仅改清单和资源，未新增 JVM 用例。用 Python 解析 XML，核对两个图标属性、前后景引用、颜色、圆盘圆心和三角顶点范围，断言通过。`aapt2 compile --dir app/src/main/res` 编译通过，检查输出压缩包得到以下 4 项，完整性校验通过。

```text
drawable_ic_launcher_foreground.xml.flat
mipmap-anydpi-v26_ic_launcher.xml.flat
mipmap-anydpi_ic_launcher.xml.flat
values_colors.arsc.flat
```

**残留风险**　本地未跑 Gradle，资源链接、清单合并、全量单测和 APK 内图标引用待协调者通过 CI 及产物解包验证。REDMI K80 桌面实际裁切效果待真机复验。
