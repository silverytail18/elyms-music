package my.elyms.music.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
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
        SettingsTopBar(onBack = onBack)

        Box(modifier = Modifier.weight(1f)) {
            when (val content = uiState.content) {
                is SettingsContentState.Loading -> SettingsLoadingPane()
                is SettingsContentState.Error -> SettingsErrorPane(
                    message = content.message,
                    onRetry = onRetry,
                )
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
                        color = MaterialTheme.colorScheme.error,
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
private fun SettingsTopBar(onBack: () -> Unit) {
    Surface(
        color = MaterialTheme.colorScheme.surface,
        tonalElevation = 1.dp,
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                TextButton(onClick = onBack) {
                    Text(text = "返回")
                }
                Spacer(modifier = Modifier.width(4.dp))
                Text(
                    text = "设置与关于",
                    style = MaterialTheme.typography.titleLarge,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
            }
            HorizontalDivider()
        }
    }
}

@Composable
private fun SettingsLoadingPane() {
    Box(
        modifier = Modifier.fillMaxSize(),
        contentAlignment = Alignment.Center,
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            CircularProgressIndicator()
            Spacer(modifier = Modifier.height(12.dp))
            Text(
                text = "正在加载设置…",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun SettingsErrorPane(
    message: String,
    onRetry: () -> Unit,
) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .padding(24.dp),
        contentAlignment = Alignment.Center,
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(
                text = message,
                style = MaterialTheme.typography.bodyLarge,
                textAlign = TextAlign.Center,
            )
            Spacer(modifier = Modifier.height(12.dp))
            Button(onClick = onRetry) {
                Text(text = "重试")
            }
        }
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
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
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
            item(key = "theme_manager") { ThemeSettingsRow(openThemes) }
        }
        item(key = "about_section") {
            AboutSectionCard(
                versionName = versionName,
                versionCode = versionCode,
            )
        }
    }
}

@Composable
private fun SectionCard(
    title: String,
    content: @Composable () -> Unit,
) {
    Surface(
        shape = RoundedCornerShape(12.dp),
        tonalElevation = 1.dp,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
            )
            content()
        }
    }
}

@Composable
private fun CacheSectionCard(
    cache: CacheUiState,
    onSelectCacheLimitGiB: (Int) -> Unit,
    onClearMediaCache: () -> Unit,
    onDismissLimitError: () -> Unit,
    onDismissClearNotice: () -> Unit,
) {
    SectionCard(title = "缓存") {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = "媒体缓存上限",
                style = MaterialTheme.typography.bodyLarge,
            )
            Text(
                text = cache.limitLabel,
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.primary,
            )
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            for (optionGiB in CACHE_LIMIT_OPTIONS_GIB) {
                val selected = cache.selectedOptionGiB == optionGiB
                if (selected) {
                    Button(
                        onClick = { onSelectCacheLimitGiB(optionGiB) },
                        enabled = !cache.isUpdatingLimit,
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 8.dp),
                        modifier = Modifier.weight(1f),
                    ) {
                        Text(text = "$optionGiB GiB", maxLines = 1)
                    }
                } else {
                    OutlinedButton(
                        onClick = { onSelectCacheLimitGiB(optionGiB) },
                        enabled = !cache.isUpdatingLimit,
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 8.dp),
                        modifier = Modifier.weight(1f),
                    ) {
                        Text(text = "$optionGiB GiB", maxLines = 1)
                    }
                }
            }
        }

        Text(
            text = CACHE_LIMIT_EFFECT_NOTE,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )

        if (!cache.limitErrorMessage.isNullOrBlank()) {
            InlineNoticeBanner(
                message = cache.limitErrorMessage,
                isError = true,
                isSuccess = false,
                onDismiss = onDismissLimitError,
            )
        }

        HorizontalDivider()

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "媒体缓存清理",
                    style = MaterialTheme.typography.bodyLarge,
                )
                Text(
                    text = "仅清除本代密文媒体缓存，保留上限、历史与队列断点",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Spacer(modifier = Modifier.width(12.dp))
            OutlinedButton(
                onClick = onClearMediaCache,
                enabled = !cache.isClearingCache,
            ) {
                Text(text = if (cache.isClearingCache) "清理中…" else "清除媒体缓存")
            }
        }

        cache.clearNotice?.let { notice ->
            InlineNoticeBanner(
                message = notice.message,
                isError = notice is CacheClearNotice.Failed,
                isSuccess = notice is CacheClearNotice.Cleared,
                onDismiss = onDismissClearNotice,
            )
        }
    }
}

@Composable
private fun AccountSectionCard(
    account: AccountUiState,
    canLogout: Boolean,
    isLoggingOut: Boolean,
    errorMessage: String?,
    onRequestLogout: () -> Unit,
    onDismissError: () -> Unit,
) {
    SectionCard(title = "账号") {
        when (account) {
            AccountUiState.LoggedOut -> {
                Text(
                    text = "未登录",
                    style = MaterialTheme.typography.bodyLarge,
                )
                Text(
                    text = "当前未登录实名账号（访客作用域不代表已登录）",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            is AccountUiState.LoggedIn -> {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = account.displayNickname,
                            style = MaterialTheme.typography.bodyLarge,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            text = "已登录",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.primary,
                        )
                    }
                    Spacer(modifier = Modifier.width(12.dp))
                    OutlinedButton(
                        onClick = onRequestLogout,
                        enabled = canLogout && !isLoggingOut,
                    ) {
                        Text(
                            text = if (isLoggingOut) "退出中…" else "退出登录",
                            color = if (canLogout && !isLoggingOut) {
                                MaterialTheme.colorScheme.error
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            },
                        )
                    }
                }
            }
        }

        if (account is AccountUiState.LoggedOut) {
            OutlinedButton(
                onClick = onRequestLogout,
                enabled = false,
            ) {
                Text(text = "退出登录")
            }
        }

        if (!errorMessage.isNullOrBlank()) {
            InlineNoticeBanner(
                message = errorMessage,
                isError = true,
                isSuccess = false,
                onDismiss = onDismissError,
            )
        }
    }
}

@Composable
private fun AboutSectionCard(
    versionName: String,
    versionCode: Int,
) {
    var licenseExpanded by remember { mutableStateOf(false) }

    SectionCard(title = "关于") {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = SettingsAboutCatalog.APP_NAME,
                style = MaterialTheme.typography.titleSmall,
            )
            Text(
                text = "版本 ${SettingsAboutCatalog.formatVersion(versionName, versionCode)}",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        HorizontalDivider()

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "应用许可证：${SettingsAboutCatalog.APP_LICENSE_SPDX}",
                    style = MaterialTheme.typography.bodyMedium,
                )
                Text(
                    text = SettingsAboutCatalog.APP_LICENSE_TITLE,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            TextButton(onClick = { licenseExpanded = !licenseExpanded }) {
                Text(text = if (licenseExpanded) "收起要点" else "查看要点")
            }
        }

        if (licenseExpanded) {
            Surface(
                shape = RoundedCornerShape(8.dp),
                color = MaterialTheme.colorScheme.surfaceVariant,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(
                    modifier = Modifier.padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    for (point in SettingsAboutCatalog.APP_LICENSE_HIGHLIGHTS) {
                        Text(
                            text = "• $point",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }

        HorizontalDivider()

        Text(
            text = "第三方组件与许可证",
            style = MaterialTheme.typography.titleSmall,
        )

        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            for (item in SettingsAboutCatalog.THIRD_PARTY_LICENSES) {
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(
                        modifier = Modifier.padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = item.name,
                                style = MaterialTheme.typography.bodyMedium,
                                modifier = Modifier.weight(1f),
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = item.license,
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.primary,
                            )
                        }
                        Text(
                            text = "版本：${item.version}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Text(
                            text = item.note,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun InlineNoticeBanner(
    message: String,
    isError: Boolean,
    isSuccess: Boolean,
    onDismiss: () -> Unit,
) {
    val containerColor = when {
        isError -> MaterialTheme.colorScheme.errorContainer
        isSuccess -> MaterialTheme.colorScheme.secondaryContainer
        else -> MaterialTheme.colorScheme.surfaceVariant
    }
    val contentColor = when {
        isError -> MaterialTheme.colorScheme.onErrorContainer
        isSuccess -> MaterialTheme.colorScheme.onSecondaryContainer
        else -> MaterialTheme.colorScheme.onSurfaceVariant
    }
    Surface(
        shape = RoundedCornerShape(8.dp),
        color = containerColor,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = message,
                style = MaterialTheme.typography.bodySmall,
                color = contentColor,
                modifier = Modifier.weight(1f),
            )
            TextButton(onClick = onDismiss) {
                Text(text = "知道了")
            }
        }
    }
}
