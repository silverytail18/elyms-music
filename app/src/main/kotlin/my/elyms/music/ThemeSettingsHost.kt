package my.elyms.music

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import my.elyms.music.domain.ThemeId
import my.elyms.music.ui.theme.background.BackgroundSettingsScreen
import my.elyms.music.ui.theme.background.PickedVisualMediaResult
import my.elyms.music.ui.theming.AstralConfigScreen
import my.elyms.music.ui.theming.FolioConfigScreen
import my.elyms.music.ui.theming.LocalOpenThemeManager
import my.elyms.music.ui.theming.ThemeManagerScreen
import my.elyms.music.ui.theming.ThemeUiController

private enum class SettingsPage { SETTINGS, MANAGER, CONFIG, BACKGROUND }

private class PendingPickerHolder {
    var onResult: ((PickedVisualMediaResult) -> Unit)? = null
}

@Composable
internal fun ThemeSettingsHost(controller: ThemeUiController, settings: @Composable () -> Unit) {
    var page by remember { mutableStateOf(SettingsPage.SETTINGS) }
    // null 表示从管理页进入全局背景，配置页深链则保留该主题，允许编辑未启用的主题。
    var editing by remember { mutableStateOf<ThemeId?>(null) }

    // 沿 U2A 依赖纪律：ActivityResult 注册留在 `:app` 宿主，`:ui` 仅发选图意图并接收结果。
    val pendingPickerCallback = remember { PendingPickerHolder() }
    val photoPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia(),
    ) { uri ->
        val callback = pendingPickerCallback.onResult
        pendingPickerCallback.onResult = null
        callback?.invoke(
            if (uri == null) {
                PickedVisualMediaResult.Cancelled
            } else {
                PickedVisualMediaResult.Selected(uri.toString())
            },
        )
    }

    val launchPhotoPicker: ((PickedVisualMediaResult) -> Unit) -> Unit = { callback ->
        pendingPickerCallback.onResult = callback
        photoPickerLauncher.launch(
            PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly),
        )
    }

    val back: () -> Unit = {
        page = when (page) {
            SettingsPage.BACKGROUND -> if (editing == null) SettingsPage.MANAGER else SettingsPage.CONFIG
            SettingsPage.CONFIG -> {
                editing = null
                SettingsPage.MANAGER
            }
            SettingsPage.MANAGER, SettingsPage.SETTINGS -> SettingsPage.SETTINGS
        }
    }
    val openBackground: () -> Unit = { page = SettingsPage.BACKGROUND }
    BackHandler(enabled = page != SettingsPage.SETTINGS, onBack = back)
    when (page) {
        SettingsPage.SETTINGS -> CompositionLocalProvider(
            LocalOpenThemeManager provides { page = SettingsPage.MANAGER },
            content = settings,
        )
        SettingsPage.MANAGER -> ThemeManagerScreen(
            controller, onBack = back,
            onConfigure = { editing = it; page = SettingsPage.CONFIG },
            onBackground = openBackground,
        )
        SettingsPage.CONFIG -> when (checkNotNull(editing)) {
            ThemeId.ASTRAL -> AstralConfigScreen(controller, back, openBackground)
            ThemeId.FOLIO -> FolioConfigScreen(controller, back, openBackground)
        }
        SettingsPage.BACKGROUND -> BackgroundSettingsScreen(
            editingTheme = editing,
            controller = controller,
            onBack = back,
            onPickImage = launchPhotoPicker,
        )
    }
}
