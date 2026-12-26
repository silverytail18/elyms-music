package my.elyms.music.ui.settings

import java.io.File
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SettingsHostRegressionTest {
    // :app 没有 JVM 测试依赖。这里用现有 :ui JUnit 守住宿主结构，不引入 Android 运行时。
    @Test
    fun playbackEffectStaysInCompositionWhenSettingsOpens() {
        val path = "app/src/main/kotlin/my/elyms/music/MainActivity.kt"
        val source = listOf(File(path), File("..", path)).first { it.isFile }.readText()
        val host = source.substringAfter("fun MusicHost(").substringBefore("CatalogShellScreen(")
            .lineSequence().joinToString(" ") { it.substringBefore("//") }
            .replace(Regex("""\s+"""), " ")

        // 原 if (!inSettings) { DisposableEffect(app) ... } 会让后面的 headerActions
        // 在重组时把 app 当成 ComposableLambdaImpl。页面条件只能放在副作用内部。
        assertFalse("不能按设置显隐移除副作用", "if (!inSettings) { DisposableEffect(" in host)
        assertTrue(
            "设置显隐须作为播放绑定副作用的键",
            "val settingsOpen = inSettings DisposableEffect(app, settingsOpen) { if (settingsOpen)" in host,
        )
        assertTrue(
            "只在主壳获取播放绑定，离开时配对释放",
            "else { app.acquirePlayback() onDispose { app.releasePlayback() } }" in host,
        )
    }
}
