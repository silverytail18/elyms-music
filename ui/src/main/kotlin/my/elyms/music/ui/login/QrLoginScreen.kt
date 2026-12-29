package my.elyms.music.ui.login

import android.content.Intent
import android.os.SystemClock
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import my.elyms.music.domain.QrDriver
import my.elyms.music.domain.QrLoginPort
import my.elyms.music.domain.QrLoginSnapshot

fun defaultElapsedRealtimeMs(): Long {
    return try {
        SystemClock.elapsedRealtime()
    } catch (_: RuntimeException) {
        // Fallback for pure JVM unit tests where android.os.SystemClock is not mocked.
        System.nanoTime() / 1_000_000L
    }
}

/**
 * Immutable render frame binding [uiState] and button callbacks to the exact same
 * [renderedSnapshot] instance so stale clicks before recomposition cannot target a newer attempt.
 */
data class QrLoginRenderFrame(
    val snapshot: QrLoginSnapshot,
    val uiState: QrLoginUiState,
    val onPrimaryAction: () -> Boolean,
    val onCancel: () -> Boolean,
)

fun createQrLoginRenderFrame(
    renderedSnapshot: QrLoginSnapshot,
    nowElapsedMs: Long,
    dispatcher: QrLoginCommandDispatcher,
    onAfterCommand: () -> Unit = {},
): QrLoginRenderFrame {
    val uiState = mapQrLoginUiState(snapshot = renderedSnapshot, nowElapsedMs = nowElapsedMs)
    return QrLoginRenderFrame(
        snapshot = renderedSnapshot,
        uiState = uiState,
        onPrimaryAction = {
            val dispatched = when (uiState.primaryAction) {
                QrLoginPrimaryAction.Start -> dispatcher.start(renderedSnapshot)
                QrLoginPrimaryAction.Refresh -> dispatcher.refresh(renderedSnapshot)
                QrLoginPrimaryAction.ConfirmCandidate -> dispatcher.confirmCandidate(renderedSnapshot)
                QrLoginPrimaryAction.None -> false
            }
            onAfterCommand()
            dispatched
        },
        onCancel = {
            val dispatched = dispatcher.cancel(renderedSnapshot)
            onAfterCommand()
            dispatched
        },
    )
}

@Composable
fun QrLoginScreen(
    port: QrLoginPort,
    modifier: Modifier = Modifier,
    clockElapsedMs: () -> Long = ::defaultElapsedRealtimeMs,
    pollIntervalMs: Long = 1_000L,
    imageDecoder: (String?) -> ImageBitmap? = ::decodeQrImageBitmap,
) {
    val dispatcher = remember(port) { QrLoginCommandDispatcher(port) }
    var snapshot: QrLoginSnapshot by remember(port) { mutableStateOf(port.snapshot) }
    var nowElapsedMs by remember { mutableLongStateOf(clockElapsedMs()) }

    LaunchedEffect(port, pollIntervalMs) {
        val interval = pollIntervalMs.coerceAtLeast(100L)
        while (true) {
            snapshot = port.snapshot
            nowElapsedMs = clockElapsedMs()
            delay(interval)
        }
    }

    // Capture a single immutable snapshot reference shared by UI mapping and action callbacks.
    val renderedSnapshot = snapshot
    val renderFrame = createQrLoginRenderFrame(
        renderedSnapshot = renderedSnapshot,
        nowElapsedMs = nowElapsedMs,
        dispatcher = dispatcher,
        onAfterCommand = {
            snapshot = port.snapshot
            nowElapsedMs = clockElapsedMs()
        },
    )
    // Decode QR bitmap strictly in-memory; never use rememberSaveable or persist payload.
    val qrBitmap = remember(renderFrame.uiState.showQr, renderedSnapshot.attemptId, renderedSnapshot.payload) {
        if (renderFrame.uiState.showQr) imageDecoder(renderedSnapshot.payload) else null
    }

    val context = LocalContext.current
    var openFailed by remember(port, renderedSnapshot.attemptId) { mutableStateOf(false) }
    QrLoginContent(
        onOpen = renderedSnapshot.launchUrl?.let {
            {
                openFailed = !dispatcher.openOnDevice(renderedSnapshot, clockElapsedMs()) { url ->
                    val intent = Intent(Intent.ACTION_VIEW, musicAuthorizationUri(url))
                        .setPackage("com.tencent.qqmusic")
                        .addCategory(Intent.CATEGORY_BROWSABLE)
                    context.startActivity(intent)
                }
            }
        },
        openFailed = openFailed,
        onSwitch = if (renderedSnapshot.canSwitchDriver) {
            {
                dispatcher.switchDriver(renderedSnapshot)
                snapshot = port.snapshot
                nowElapsedMs = clockElapsedMs()
            }
        } else null,
        driver = renderedSnapshot.driver,
        uiState = renderFrame.uiState,
        qrBitmap = qrBitmap,
        onPrimaryAction = { renderFrame.onPrimaryAction() },
        onCancel = { renderFrame.onCancel() },
        modifier = modifier,
    )
}

@Composable
fun QrLoginContent(
    uiState: QrLoginUiState,
    qrBitmap: ImageBitmap?,
    onPrimaryAction: () -> Unit,
    onCancel: () -> Unit,
    modifier: Modifier = Modifier,
    onOpen: (() -> Unit)? = null,
    openFailed: Boolean = false,
    onSwitch: (() -> Unit)? = null,
    driver: QrDriver = QrDriver.Mobile,
) {
    Surface(
        modifier = modifier.fillMaxSize(),
        color = MaterialTheme.colorScheme.background,
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 24.dp, vertical = 32.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            Text(
                text = uiState.headline,
                style = MaterialTheme.typography.headlineSmall,
                textAlign = TextAlign.Center,
            )

            Spacer(modifier = Modifier.height(12.dp))

            Text(
                text = uiState.detail,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )

            if (uiState.showQr) {
                Spacer(modifier = Modifier.height(24.dp))
                QrCodeDisplayBox(qrBitmap = qrBitmap)
                uiState.countdownLabel?.let { label ->
                    Spacer(modifier = Modifier.height(12.dp))
                    Text(
                        text = label,
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.primary,
                        textAlign = TextAlign.Center,
                    )
                }
                if (onOpen != null) {
                    Spacer(modifier = Modifier.height(16.dp))
                    Button(onClick = onOpen, modifier = Modifier.fillMaxWidth()) {
                        Text("用 QQ 音乐 App 打开确认")
                    }
                    if (openFailed) {
                        Text(
                            text = "无法打开 QQ 音乐，请检查是否已安装，或用另一台设备扫码。",
                            color = MaterialTheme.colorScheme.error,
                            textAlign = TextAlign.Center,
                        )
                    }
                }
            }

            if (uiState.isLoading) {
                Spacer(modifier = Modifier.height(24.dp))
                CircularProgressIndicator()
            }

            if (uiState.autoRetryStopped) {
                Spacer(modifier = Modifier.height(20.dp))
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.errorContainer,
                    ),
                ) {
                    Text(
                        text = "自动重试已停止，当前会话不会继续轮询。",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onErrorContainer,
                        modifier = Modifier.padding(16.dp),
                    )
                }
            }

            uiState.primaryActionLabel?.let { label ->
                if (uiState.primaryAction != QrLoginPrimaryAction.None) {
                    Spacer(modifier = Modifier.height(24.dp))
                    Button(
                        onClick = onPrimaryAction,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(text = label)
                    }
                }
            }

            if (onSwitch != null) {
                Spacer(modifier = Modifier.height(12.dp))
                OutlinedButton(onClick = onSwitch, modifier = Modifier.fillMaxWidth()) {
                    Text(if (driver == QrDriver.Mobile) "切换到 QQ 扫码（备用）" else "切换到 QQ 音乐扫码")
                }
            }

            if (uiState.canCancel) {
                Spacer(modifier = Modifier.height(12.dp))
                OutlinedButton(
                    onClick = onCancel,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(text = "取消登录")
                }
            }
        }
    }
}

@Composable
private fun QrCodeDisplayBox(
    qrBitmap: ImageBitmap?,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier.size(220.dp),
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(12.dp),
            contentAlignment = Alignment.Center,
        ) {
            if (qrBitmap != null) {
                Image(
                    bitmap = qrBitmap,
                    contentDescription = "QQ 音乐登录二维码",
                    modifier = Modifier.fillMaxSize(),
                    contentScale = ContentScale.Fit,
                )
            } else {
                Text(
                    text = "二维码暂不可用\n请稍候或重新获取",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                )
            }
        }
    }
}
