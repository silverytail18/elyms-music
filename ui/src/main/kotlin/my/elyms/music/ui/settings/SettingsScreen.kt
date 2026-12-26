package my.elyms.music.ui.settings

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import my.elyms.music.ui.catalog.SkeletonRows
import my.elyms.music.ui.catalog.SlidingPill
import my.elyms.music.ui.shell.*
import my.elyms.music.ui.theme.*
import my.elyms.music.domain.AccountPort
import my.elyms.music.domain.AccountScope
import my.elyms.music.domain.SettingsPort
import my.elyms.music.ui.theming.LocalOpenThemeManager
import my.elyms.music.ui.theming.ThemeSettingsRow

@Composable
fun SettingsScreen(
    settingsPort: SettingsPort,
    accountPort: AccountPort,
    scope: AccountScope,
    versionName: String,
    versionCode: Int,
    onBack: () -> Unit,
) {
    // 按 (scope, settingsPort, accountPort) 严格隔离控制器与状态，避免切代渲染旧状态或遗留在途回调。
    key(scope, settingsPort, accountPort) {
        val controller = remember(scope, settingsPort, accountPort) {
            SettingsUiController(
                settingsPort = settingsPort,
                accountPort = accountPort,
                initialScope = scope,
            )
        }
        val rawState by controller.state.collectAsState()
        val uiState = resolveScopedSettingsUiState(expectedScope = scope, state = rawState)
        val coroutineScope = rememberCoroutineScope()

        LaunchedEffect(controller) {
            controller.load()
        }
        DisposableEffect(controller) {
            onDispose {
                controller.close()
            }
        }

        SettingsContent(
            uiState = uiState,
            versionName = versionName,
            versionCode = versionCode,
            onBack = onBack,
            onRetry = {
                coroutineScope.launch {
                    controller.load()
                }
            },
            onSelectCacheLimitGiB = { gib ->
                coroutineScope.launch {
                    controller.selectCacheLimitGiB(gib)
                }
            },
            onClearMediaCache = {
                coroutineScope.launch {
                    controller.clearMediaCache()
                }
            },
            onDismissCacheLimitError = { controller.dismissCacheLimitError() },
            onDismissCacheClearNotice = { controller.dismissCacheClearNotice() },
            onRequestLogout = { controller.requestLogout() },
            onConfirmLogout = {
                coroutineScope.launch {
                    controller.confirmLogout()
                }
            },
            onCancelLogout = { controller.cancelLogout() },
            onDismissAccountError = { controller.dismissAccountError() },
        )
    }
}

@Composable
fun SettingsContent(
    uiState: SettingsUiState,
    versionName: String,
    versionCode: Int,
    onBack: () -> Unit,
    onRetry: () -> Unit,
    onSelectCacheLimitGiB: (Int) -> Unit,
    onClearMediaCache: () -> Unit,
    onDismissCacheLimitError: () -> Unit,
    onDismissCacheClearNotice: () -> Unit,
    onRequestLogout: () -> Unit,
    onConfirmLogout: () -> Unit,
    onCancelLogout: () -> Unit,
    onDismissAccountError: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(modifier = modifier.fillMaxSize()) {
        SecondaryHeader("设置与关于", onBack)

        Box(modifier = Modifier.weight(1f)) {
            when (val content = uiState.content) {
                is SettingsContentState.Loading -> Box(Modifier.padding(ElymsSpacing.page)) {
                    SkeletonRows("正在加载设置…")
                }
                is SettingsContentState.Error -> FolioEmpty(Glyph.Settings, "未能载入设置",
                    content.message, action = "重试", onAction = onRetry)
                is SettingsContentState.Ready -> {
                    SettingsReadyBody(
                        ready = content,
                        canLogout = uiState.canLogout,
                        isLoggingOut = uiState.isLoggingOut,
                        versionName = versionName,
                        versionCode = versionCode,
                        onSelectCacheLimitGiB = onSelectCacheLimitGiB,
                        onClearMediaCache = onClearMediaCache,
                        onDismissCacheLimitError = onDismissCacheLimitError,
                        onDismissCacheClearNotice = onDismissCacheClearNotice,
                        onRequestLogout = onRequestLogout,
                        onDismissAccountError = onDismissAccountError,
                    )
                    BottomFog()
                }
            }
        }
    }

    if (uiState.isLogoutDialogVisible) {
        AlertDialog(
            onDismissRequest = onCancelLogout,
            title = { Text(text = P5_LOGOUT_DIALOG_TITLE) },
            text = { Text(text = P5_LOGOUT_CONFIRM_MESSAGE) },
            confirmButton = {
                TextButton(onClick = onConfirmLogout) {
                    Text(
                        text = "确认退出",
                        color = LocalElymsColors.current.accentDanger,
                    )
                }
            },
            dismissButton = {
                TextButton(onClick = onCancelLogout) {
                    Text(text = "取消")
                }
            },
        )
    }
}

@Composable
private fun SettingsReadyBody(
    ready: SettingsContentState.Ready,
    canLogout: Boolean,
    isLoggingOut: Boolean,
    versionName: String,
    versionCode: Int,
    onSelectCacheLimitGiB: (Int) -> Unit,
    onClearMediaCache: () -> Unit,
    onDismissCacheLimitError: () -> Unit,
    onDismissCacheClearNotice: () -> Unit,
    onRequestLogout: () -> Unit,
    onDismissAccountError: () -> Unit,
) {
    val openThemes = LocalOpenThemeManager.current
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = ElymsSpacing.page, end = ElymsSpacing.page,
            top = ElymsSpacing.headerTop, bottom = ElymsInsets.secondaryBottom - ElymsInsets.safeBottom),
        verticalArrangement = Arrangement.spacedBy(ElymsSpacing.groupGap),
    ) {
        item(key = "cache_section") {
            CacheSectionCard(
                cache = ready.cache,
                onSelectCacheLimitGiB = onSelectCacheLimitGiB,
                onClearMediaCache = onClearMediaCache,
                onDismissLimitError = onDismissCacheLimitError,
                onDismissClearNotice = onDismissCacheClearNotice,
            )
        }
        item(key = "account_section") {
            AccountSectionCard(
                account = ready.account,
                canLogout = canLogout,
                isLoggingOut = isLoggingOut,
                errorMessage = ready.accountErrorMessage,
                onRequestLogout = onRequestLogout,
                onDismissError = onDismissAccountError,
            )
        }
        if (openThemes != null) {
            item(key = "theme_manager") { FolioSurface { ThemeSettingsRow(openThemes) } }
        }
        item(key = "about_section") {
            AboutSectionCard(
                versionName = versionName,
                versionCode = versionCode,
            )
        }
        item(key = "version") {
            Text("Elyms Music · ${SettingsAboutCatalog.formatVersion(versionName, versionCode)}",
                Modifier.fillMaxWidth(), style = LocalElymsTypography.current.metaCaption,
                color = LocalElymsColors.current.inkTertiary, textAlign = TextAlign.Center)
        }
    }
}

@Composable
private fun SectionCard(title: String, content: @Composable ColumnScope.() -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(ElymsSpacing.groupLabelGap)) {
        Text(title, style = LocalElymsTypography.current.sectionTitle, color = LocalElymsColors.current.inkSecondary)
        FolioSurface {
            Column(Modifier.fillMaxWidth().padding(horizontal = ElymsSpacing.cardHorizontal,
                vertical = ElymsSpacing.cardVertical), content = content)
        }
    }
}

@Composable
private fun SectionDivider() {
    HorizontalDivider(Modifier.padding(vertical = ElymsSpacing.dividerGap),
        thickness = ElymsSpacing.hairline, color = LocalElymsColors.current.hairline)
}

@Composable
private fun CacheSectionCard(
    cache: CacheUiState,
    onSelectCacheLimitGiB: (Int) -> Unit,
    onClearMediaCache: () -> Unit,
    onDismissLimitError: () -> Unit,
    onDismissClearNotice: () -> Unit,
) {
    val colors = LocalElymsColors.current
    val type = LocalElymsTypography.current
    SectionCard("缓存") {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("媒体缓存上限", Modifier.weight(1f), style = type.rowTitle)
            Text(cache.limitLabel, style = type.metaCaption, color = colors.accentSage)
        }
        Spacer(Modifier.height(12.dp))
        SlidingPill(CACHE_LIMIT_OPTIONS_GIB.map { "$it GiB" },
            CACHE_LIMIT_OPTIONS_GIB.indexOfFirst { it == cache.selectedOptionGiB },
            { onSelectCacheLimitGiB(CACHE_LIMIT_OPTIONS_GIB[it]) },
            Modifier.fillMaxWidth().height(38.dp).background(colors.surfaceRecessed, CircleShape),
            enabled = !cache.isUpdatingLimit)
        Text(CACHE_LIMIT_EFFECT_NOTE, Modifier.padding(top = ElymsSpacing.descriptionGap),
            style = type.bodySmall, color = colors.inkSecondary)
        cache.limitErrorMessage?.let { InlineNotice(it, onDismissLimitError, error = true) }
        SectionDivider()
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f).padding(end = 12.dp)) {
                Text("媒体缓存清理", style = type.rowTitle)
                Text("仅清除本代密文媒体缓存，保留上限、历史与队列断点",
                    Modifier.padding(top = ElymsSpacing.descriptionGap), style = type.metaCaption, color = colors.inkSecondary)
            }
            FolioAction(cache.clearActionLabel(), onClearMediaCache, enabled = cache.canClearMedia())
        }
        cache.clearNotice?.let { notice ->
            InlineNotice(notice.message, onDismissClearNotice, error = notice is CacheClearNotice.Failed,
                success = notice is CacheClearNotice.Cleared)
        }
    }
}

internal fun CacheUiState.clearActionLabel() = when {
    isClearingCache -> "清理中…"
    clearNotice is CacheClearNotice.Cleared -> "已清理"
    else -> "清除"
}

internal fun CacheUiState.canClearMedia() = !isClearingCache && clearNotice !is CacheClearNotice.Cleared

@Composable
private fun AccountSectionCard(
    account: AccountUiState,
    canLogout: Boolean,
    isLoggingOut: Boolean,
    errorMessage: String?,
    onRequestLogout: () -> Unit,
    onDismissError: () -> Unit,
) {
    val type = LocalElymsTypography.current
    val colors = LocalElymsColors.current
    val loggedIn = account is AccountUiState.LoggedIn
    val surface by animateColorAsState(if (loggedIn) colors.accentSageSoft else colors.surfaceRecessed,
        tween(ElymsMotion.T2, easing = ElymsMotion.standardFluid), label = "账号状态")
    SectionCard("账号") {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f).padding(end = 12.dp)) {
                Text(if (loggedIn) "已登录账号" else "账号状态", style = type.rowTitle)
                if (account is AccountUiState.LoggedIn) {
                    if (account.displayNickname != AccountUiState.DEFAULT_LOGGED_IN_NICKNAME) {
                        Text(account.displayNickname, style = type.metaCaption, color = colors.inkSecondary,
                            maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                } else {
                    Text("当前未登录实名账号（访客作用域不代表已登录）",
                        style = type.metaCaption, color = colors.inkSecondary)
                }
            }
            Row(Modifier.background(surface, CircleShape).padding(horizontal = 10.dp, vertical = 5.dp),
                verticalAlignment = Alignment.CenterVertically) {
                if (loggedIn) {
                    Box(Modifier.size(6.dp).background(colors.accentSage, CircleShape))
                    Spacer(Modifier.width(6.dp))
                }
                Text(if (loggedIn) "已登录" else "未登录", style = type.metaCaption,
                    color = if (loggedIn) colors.accentSage else colors.inkSecondary)
            }
        }
        SectionDivider()
        FolioAction(if (isLoggingOut) "退出中…" else "退出登录", onRequestLogout, Modifier.fillMaxWidth(),
            enabled = canLogout && !isLoggingOut, danger = true)
        errorMessage?.let { InlineNotice(it, onDismissError, error = true) }
    }
}

@Composable
private fun AboutSectionCard(versionName: String, versionCode: Int) {
    var expanded by remember { mutableStateOf(false) }
    val type = LocalElymsTypography.current
    val colors = LocalElymsColors.current
    SectionCard("关于") {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(SettingsAboutCatalog.APP_NAME, Modifier.weight(1f), style = type.sectionTitle)
            Text("版本 ${SettingsAboutCatalog.formatVersion(versionName, versionCode)}",
                style = type.metaCaption, color = colors.inkSecondary)
        }
        SectionDivider()
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f).padding(end = 8.dp)) {
                Text("应用许可证：${SettingsAboutCatalog.APP_LICENSE_SPDX}", style = type.rowTitle)
                Text(SettingsAboutCatalog.APP_LICENSE_TITLE, Modifier.padding(top = ElymsSpacing.descriptionGap),
                    style = type.metaCaption, color = colors.inkSecondary)
            }
            FolioAction(if (expanded) "收起要点" else "查看要点", { expanded = !expanded })
        }
        AnimatedVisibility(expanded,
            enter = expandVertically(tween(ElymsMotion.T2, easing = ElymsMotion.standardFluid), expandFrom = Alignment.Top),
            exit = shrinkVertically(tween(ElymsMotion.T2, easing = ElymsMotion.standardFluid), shrinkTowards = Alignment.Top)) {
            Column(Modifier.padding(top = 12.dp).fillMaxWidth()
                .background(colors.surfaceRecessed, RoundedCornerShape(ElymsRadius.thumb)).padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(ElymsSpacing.paragraphGap)) {
                SettingsAboutCatalog.APP_LICENSE_HIGHLIGHTS.forEach {
                    Text("• $it", style = type.bodySmall, color = colors.inkSecondary)
                }
            }
        }
        SectionDivider()
        Text("第三方组件与许可证", style = type.rowTitle)
        SettingsAboutCatalog.THIRD_PARTY_LICENSES.forEachIndexed { index, item ->
            if (index > 0) HorizontalDivider(thickness = ElymsSpacing.hairline, color = colors.hairline)
            LicenseRow(item)
        }
    }
}

@Composable
private fun LicenseRow(item: ThirdPartyLicenseItem) {
    val type = LocalElymsTypography.current
    val colors = LocalElymsColors.current
    Column(Modifier.fillMaxWidth().padding(vertical = ElymsSpacing.componentVertical)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f).padding(end = 8.dp)) {
                Text(item.name, style = type.rowTitle, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(item.license, style = type.metaCaption, color = colors.accentSage)
            }
            // 长修订号可横向滚动查看全文，不能将组件名挤出视口。
            Box(Modifier.fillMaxWidth(0.42f), contentAlignment = Alignment.CenterEnd) {
                Text(item.version, Modifier.horizontalScroll(rememberScrollState()), style = type.microTime,
                    color = colors.inkSecondary, maxLines = 1, softWrap = false)
            }
        }
        Text(item.note, Modifier.padding(top = ElymsSpacing.descriptionGap),
            style = type.bodySmall, color = colors.inkSecondary)
    }
}
