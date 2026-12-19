package dev.vibex.companion.app.ui

import android.media.MediaCodec
import android.media.MediaFormat
import android.os.Build
import android.view.Surface
import android.view.SurfaceHolder
import android.view.SurfaceView
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DesktopWindows
import androidx.compose.material.icons.rounded.Keyboard
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.OpenInFull
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.TouchApp
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import dev.vibex.companion.HostApi
import dev.vibex.companion.HostOrigin
import dev.vibex.companion.PairingClient
import dev.vibex.companion.RemoteScreenFramePacket
import dev.vibex.companion.RemoteScreenSource
import dev.vibex.companion.RemoteScreenSourcesResponse
import dev.vibex.remote.v1.JsonValue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import java.util.concurrent.TimeUnit

private class H264SurfaceDecoder {
    private var codec: MediaCodec? = null
    private var surface: Surface? = null
    private var configuredWidth = 0
    private var configuredHeight = 0
    private var ptsUs = 0L

    @Synchronized
    fun attachSurface(s: Surface?) {
        surface = s
        if (s == null) releaseCodec()
    }

    @Synchronized
    fun reset() {
        releaseCodec()
    }

    @Synchronized
    fun decode(annexB: ByteArray, width: Int, height: Int, isKeyframe: Boolean) {
        val targetSurface = surface ?: return
        if (!targetSurface.isValid) return
        val w = if (width > 0) width else 1280
        val h = if (height > 0) height else 720
        if (codec == null || configuredWidth != w || configuredHeight != h) {
            if (!isKeyframe) return
            releaseCodec()
            val mc = runCatching { MediaCodec.createDecoderByType(MediaFormat.MIMETYPE_VIDEO_AVC) }.getOrNull() ?: return
            val format = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, w, h)
            format.setInteger(MediaFormat.KEY_PRIORITY, 0)
            format.setInteger(MediaFormat.KEY_OPERATING_RATE, 90)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                format.setInteger(MediaFormat.KEY_LOW_LATENCY, 1)
            }
            runCatching {
                mc.configure(format, targetSurface, null, 0)
                mc.start()
                codec = mc
                configuredWidth = w
                configuredHeight = h
            }.onFailure {
                runCatching { mc.release() }
                return
            }
        }
        val active = codec ?: return
        runCatching {
            val inIdx = active.dequeueInputBuffer(4_000)
            if (inIdx >= 0) {
                val buf = active.getInputBuffer(inIdx)
                buf?.clear()
                buf?.put(annexB)
                val flags = if (isKeyframe) MediaCodec.BUFFER_FLAG_KEY_FRAME else 0
                active.queueInputBuffer(inIdx, 0, annexB.size, System.nanoTime() / 1000L, flags)
            }
            val info = MediaCodec.BufferInfo()
            var latestIdx = -1
            var outIdx = active.dequeueOutputBuffer(info, 0)
            while (outIdx >= 0) {
                if (latestIdx >= 0) {
                    active.releaseOutputBuffer(latestIdx, false)
                }
                latestIdx = outIdx
                outIdx = active.dequeueOutputBuffer(info, 0)
            }
            if (latestIdx >= 0) {
                active.releaseOutputBuffer(latestIdx, true)
            }
        }
    }

    @Synchronized
    fun releaseCodec() {
        val c = codec
        codec = null
        configuredWidth = 0
        configuredHeight = 0
        if (c != null) {
            runCatching { c.stop() }
            runCatching { c.release() }
        }
    }
}

@Composable
fun RemoteScreenOverlay(
    origin: HostOrigin,
    accessToken: String,
    api: HostApi,
    onDismiss: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val decoder = remember { H264SurfaceDecoder() }
    val httpClient = remember {
        OkHttpClient.Builder()
            .pingInterval(15, TimeUnit.SECONDS)
            .readTimeout(0, TimeUnit.MILLISECONDS)
            .build()
    }

    var sources by remember { mutableStateOf<RemoteScreenSourcesResponse?>(null) }
    var activeSource by remember { mutableStateOf<RemoteScreenSource?>(null) }
    var sourceMenuExpanded by remember { mutableStateOf(false) }
    var trackpadMode by remember { mutableStateOf(true) }
    var sensitivityLevel by remember { mutableIntStateOf(1) } // 0 = 精细, 1 = 标准, 2 = 快速
    var isPadDragging by remember { mutableStateOf(false) }
    var isDragLocked by remember { mutableStateOf(false) }
    var cursorContextKind by remember { mutableStateOf("none") }
    var cursorContextLabel by remember { mutableStateOf("") }
    var cursorContextPassword by remember { mutableStateOf(false) }
    var showShortcutBar by remember { mutableStateOf(true) }
    var showTextDialog by remember { mutableStateOf(false) }
    var textDraft by remember { mutableStateOf("") }
    var isConnecting by remember { mutableStateOf(true) }
    var isConnected by remember { mutableStateOf(false) }
    var errorMessage by remember { mutableStateOf<String?>(null) }
    var needsScreenPermission by remember { mutableStateOf(false) }
    var accessibilityGranted by remember { mutableStateOf(true) }
    var requestingPermissions by remember { mutableStateOf(false) }
    var rttMs by remember { mutableStateOf<Int?>(null) }
    var fps by remember { mutableIntStateOf(0) }
    var webSocket by remember { mutableStateOf<WebSocket?>(null) }

    fun sendJson(fields: Map<String, JsonValue>) {
        val encoded = JsonValue.Object(fields).encode()
        webSocket?.send(encoded)
    }

    fun connectWs(source: RemoteScreenSource?) {
        webSocket?.close(1000, "reconnect")
        webSocket = null
        decoder.reset()
        isConnecting = true
        errorMessage = null

        val isRelay = origin.resolve("").lowercase().let { it.contains("/t/") || it.startsWith("https://") }
        val wsUrl = api.remoteScreenWsUrl(
            origin = origin,
            sourceKind = source?.kind ?: "display",
            sourceId = source?.id,
            maxWidth = if (isRelay) 1280 else 1920,
            fps = if (isRelay) 60 else 90,
            bitrate = if (isRelay) 2_500_000 else 10_000_000,
        )
        val req = Request.Builder()
            .url(wsUrl)
            .header("Authorization", "Bearer $accessToken")
            .header(PairingClient.PROTOCOL_HEADER, PairingClient.CLIENT_PROTOCOL_VERSION)
            .build()

        var frameCount = 0
        var fpsWindowStart = System.currentTimeMillis()
        val ws = httpClient.newWebSocket(
            req,
            object : WebSocketListener() {
                override fun onOpen(webSocket: WebSocket, response: Response) {
                    isConnected = true
                    isConnecting = false
                }

                override fun onMessage(webSocket: WebSocket, bytes: ByteString) {
                    val packet = RemoteScreenFramePacket.parse(bytes.toByteArray()) ?: return
                    decoder.decode(packet.payload, packet.width, packet.height, packet.isKeyframe)
                    frameCount += 1
                    val now = System.currentTimeMillis()
                    val elapsed = now - fpsWindowStart
                    if (elapsed >= 1000L) {
                        fps = ((frameCount * 1000.0) / elapsed).toInt()
                        frameCount = 0
                        fpsWindowStart = now
                    }
                }

                override fun onMessage(webSocket: WebSocket, text: String) {
                    val obj = runCatching { JsonValue.parse(text) as? JsonValue.Object }.getOrNull() ?: return
                    val type = (obj.value["type"] as? JsonValue.Text)?.value
                    if (type == "pong") {
                        val sent = (obj.value["ts"] as? JsonValue.Number)?.value?.toLong() ?: return
                        rttMs = (System.currentTimeMillis() - sent).toInt().coerceAtLeast(1)
                    } else if (type == "cursorContext") {
                        cursorContextKind = (obj.value["kind"] as? JsonValue.Text)?.value ?: "none"
                        cursorContextLabel = (obj.value["label"] as? JsonValue.Text)?.value ?: ""
                        cursorContextPassword = (obj.value["isPassword"] as? JsonValue.Bool)?.value ?: false
                    }
                }

                override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                    isConnected = false
                    isConnecting = false
                    errorMessage = "远程画面连接已断开：${t.message.orEmpty()}"
                }

                override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                    isConnected = false
                }
            },
        )
        webSocket = ws
    }

    fun startSession() {
        scope.launch {
            isConnecting = true
            errorMessage = null
            needsScreenPermission = false
            runCatching {
                withContext(Dispatchers.IO) { api.listRemoteScreenSources(origin, accessToken) }
            }.onSuccess { fetched ->
                sources = fetched
                accessibilityGranted = fetched.accessibilityGranted
                if (!fetched.screenRecordingGranted) {
                    isConnecting = false
                    needsScreenPermission = true
                    return@onSuccess
                }
                val initial = activeSource ?: fetched.displays.firstOrNull() ?: fetched.windows.firstOrNull()
                activeSource = initial
                connectWs(initial)
            }.onFailure { err ->
                isConnecting = false
                errorMessage = "无法获取远程屏幕源：${err.message.orEmpty()}"
            }
        }
    }

    fun requestHostPermissions(scopeName: String = "all") {
        scope.launch {
            requestingPermissions = true
            runCatching {
                withContext(Dispatchers.IO) {
                    api.requestRemoteScreenPermissions(origin, accessToken, scopeName)
                }
            }.onSuccess { (screenOk, accessOk) ->
                accessibilityGranted = accessOk
                if (screenOk && needsScreenPermission) {
                    startSession()
                }
            }
            requestingPermissions = false
        }
    }

    LaunchedEffect(Unit) {
        startSession()
    }

    LaunchedEffect(isConnected) {
        while (isActive && isConnected) {
            delay(2_000L)
            sendJson(
                mapOf(
                    "type" to JsonValue.Text("ping"),
                    "ts" to JsonValue.Number(System.currentTimeMillis().toDouble()),
                ),
            )
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            webSocket?.close(1000, "closed")
            webSocket = null
            decoder.releaseCodec()
        }
    }

    val studioBg = Color(0xFF0B0C0E)
    val deckSurface = Color(0xFF15171A)
    val keycapSurface = Color(0xFF202227)
    val hairline = Color.White.copy(alpha = 0.11f)
    val isRelay = origin.resolve("").lowercase().let { it.contains("/t/") || it.startsWith("https://") }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(studioBg)
                .statusBarsPadding()
                .navigationBarsPadding(),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            // Top single-line studio bar
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Box(
                    modifier = Modifier
                        .size(34.dp)
                        .clip(CircleShape)
                        .background(deckSurface)
                        .border(0.6.dp, hairline, CircleShape)
                        .clickable(onClick = onDismiss),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(Icons.Rounded.Close, contentDescription = "关闭", tint = Color.White, modifier = Modifier.size(17.dp))
                }

                Box(modifier = Modifier.weight(1f, fill = false)) {
                    Row(
                        modifier = Modifier
                            .height(34.dp)
                            .clip(CircleShape)
                            .background(deckSurface)
                            .border(0.6.dp, hairline, CircleShape)
                            .clickable { sourceMenuExpanded = true }
                            .padding(horizontal = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                    ) {
                        Icon(Icons.Rounded.DesktopWindows, contentDescription = null, tint = Color.White.copy(alpha = 0.85f), modifier = Modifier.size(14.dp))
                        Text(
                            text = activeSource?.displayTitle ?: "选择画面源",
                            color = Color.White,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Icon(Icons.Rounded.KeyboardArrowDown, contentDescription = null, tint = Color.White.copy(alpha = 0.6f), modifier = Modifier.size(14.dp))
                    }

                    DropdownMenu(
                        expanded = sourceMenuExpanded,
                        onDismissRequest = { sourceMenuExpanded = false },
                    ) {
                        sources?.displays.orEmpty().forEach { disp ->
                            DropdownMenuItem(
                                text = {
                                    Column {
                                        Text(disp.title, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        disp.menuSubtitle?.let { sub ->
                                            Text(sub, fontSize = 11.sp, color = Color.Gray, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        }
                                    }
                                },
                                onClick = {
                                    sourceMenuExpanded = false
                                    activeSource = disp
                                    decoder.reset()
                                    sendJson(
                                        mapOf(
                                            "type" to JsonValue.Text("switchSource"),
                                            "sourceKind" to JsonValue.Text(disp.kind),
                                            "sourceId" to JsonValue.Text(disp.id),
                                        ),
                                    )
                                },
                            )
                        }
                        sources?.windows.orEmpty().forEach { win ->
                            DropdownMenuItem(
                                text = {
                                    Column {
                                        Text(win.appName, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        win.menuSubtitle?.let { sub ->
                                            Text(sub, fontSize = 11.sp, color = Color.Gray, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        }
                                    }
                                },
                                onClick = {
                                    sourceMenuExpanded = false
                                    activeSource = win
                                    decoder.reset()
                                    sendJson(
                                        mapOf(
                                            "type" to JsonValue.Text("switchSource"),
                                            "sourceKind" to JsonValue.Text(win.kind),
                                            "sourceId" to JsonValue.Text(win.id),
                                        ),
                                    )
                                },
                            )
                        }
                        DropdownMenuItem(
                            text = { Text("刷新窗口列表") },
                            leadingIcon = { Icon(Icons.Rounded.Refresh, contentDescription = null) },
                            onClick = {
                                sourceMenuExpanded = false
                                scope.launch {
                                    runCatching {
                                        withContext(Dispatchers.IO) { api.listRemoteScreenSources(origin, accessToken) }
                                    }.onSuccess { sources = it }
                                }
                            },
                        )
                    }
                }

                Spacer(modifier = Modifier.weight(1f))

                if (isConnected) {
                    val rttText = rttMs?.let { "${it}ms" } ?: "—"
                    Row(
                        modifier = Modifier
                            .height(34.dp)
                            .clip(CircleShape)
                            .background(deckSurface)
                            .border(0.6.dp, hairline, CircleShape)
                            .padding(horizontal = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                    ) {
                        Box(
                            modifier = Modifier
                                .size(6.5.dp)
                                .clip(CircleShape)
                                .background(if (isRelay) Color(0xFFFF9F0A) else Color(0xFF30D158)),
                        )
                        Text(
                            text = "$rttText · ${fps}fps",
                            color = Color.White,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                        )
                    }
                }

                Box(
                    modifier = Modifier
                        .size(34.dp)
                        .clip(CircleShape)
                        .background(deckSurface)
                        .border(0.6.dp, hairline, CircleShape)
                        .clickable { showTextDialog = true },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(Icons.Rounded.Keyboard, contentDescription = "键盘输入", tint = Color.White, modifier = Modifier.size(17.dp))
                }
            }

            // Framed Video Stage
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .padding(horizontal = 10.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(Color.Black)
                    .border(0.6.dp, hairline, RoundedCornerShape(14.dp)),
            ) {
                AndroidView(
                    factory = { ctx ->
                        SurfaceView(ctx).apply {
                            holder.addCallback(
                                object : SurfaceHolder.Callback {
                                    override fun surfaceCreated(holder: SurfaceHolder) {
                                        decoder.attachSurface(holder.surface)
                                    }

                                    override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) = Unit

                                    override fun surfaceDestroyed(holder: SurfaceHolder) {
                                        decoder.attachSurface(null)
                                    }
                                },
                            )
                        }
                    },
                    modifier = Modifier
                        .fillMaxSize()
                        .pointerInput(trackpadMode) {
                            detectDragGestures { change, dragAmount ->
                                change.consume()
                                val w = size.width.toFloat().coerceAtLeast(1f)
                                val h = size.height.toFloat().coerceAtLeast(1f)
                                if (trackpadMode) {
                                    sendJson(
                                        mapOf(
                                            "type" to JsonValue.Text("move"),
                                            "dx" to JsonValue.Number((dragAmount.x / w) * 1.4),
                                            "dy" to JsonValue.Number((dragAmount.y / h) * 1.4),
                                        ),
                                    )
                                } else {
                                    sendJson(
                                        mapOf(
                                            "type" to JsonValue.Text("move"),
                                            "x" to JsonValue.Number((change.position.x / w).coerceIn(0f, 1f).toDouble()),
                                            "y" to JsonValue.Number((change.position.y / h).coerceIn(0f, 1f).toDouble()),
                                        ),
                                    )
                                }
                            }
                        }
                        .pointerInput(trackpadMode) {
                            detectTapGestures(
                                onTap = { pos ->
                                    if (trackpadMode) {
                                        sendJson(mapOf("type" to JsonValue.Text("click")))
                                    } else {
                                        val w = size.width.toFloat().coerceAtLeast(1f)
                                        val h = size.height.toFloat().coerceAtLeast(1f)
                                        sendJson(
                                            mapOf(
                                                "type" to JsonValue.Text("click"),
                                                "x" to JsonValue.Number((pos.x / w).coerceIn(0f, 1f).toDouble()),
                                                "y" to JsonValue.Number((pos.y / h).coerceIn(0f, 1f).toDouble()),
                                            ),
                                        )
                                    }
                                },
                                onDoubleTap = { pos ->
                                    if (trackpadMode) {
                                        sendJson(mapOf("type" to JsonValue.Text("doubleClick")))
                                    } else {
                                        val w = size.width.toFloat().coerceAtLeast(1f)
                                        val h = size.height.toFloat().coerceAtLeast(1f)
                                        sendJson(
                                            mapOf(
                                                "type" to JsonValue.Text("doubleClick"),
                                                "x" to JsonValue.Number((pos.x / w).coerceIn(0f, 1f).toDouble()),
                                                "y" to JsonValue.Number((pos.y / h).coerceIn(0f, 1f).toDouble()),
                                            ),
                                        )
                                    }
                                },
                            )
                        },
                )

                if (isConnecting) {
                    Row(
                        modifier = Modifier
                            .align(Alignment.Center)
                            .clip(CircleShape)
                            .background(Color.Black.copy(alpha = 0.72f))
                            .border(0.5.dp, hairline, CircleShape)
                            .padding(horizontal = 16.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        CircularProgressIndicator(color = Color.White, strokeWidth = 2.dp, modifier = Modifier.size(16.dp))
                        Text("正在连接远程画面…", color = Color.White, fontSize = 12.sp)
                    }
                } else if (needsScreenPermission) {
                    Column(
                        modifier = Modifier
                            .align(Alignment.Center)
                            .padding(horizontal = 24.dp)
                            .clip(RoundedCornerShape(18.dp))
                            .background(Color.Black.copy(alpha = 0.85f))
                            .border(0.6.dp, hairline, RoundedCornerShape(18.dp))
                            .padding(18.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Text("首次使用需在电脑端授权", color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                        Text("屏幕录制：未授权（查看画面必选）", color = Color(0xFFFF9F0A), fontSize = 12.sp)
                        Text(
                            text = if (accessibilityGranted) "辅助功能：已授权" else "辅助功能：未授权（远程鼠键操控推荐）",
                            color = if (accessibilityGranted) Color(0xFF30D158) else Color(0xFFFF9F0A),
                            fontSize = 12.sp,
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(
                                enabled = !requestingPermissions,
                                onClick = { requestHostPermissions("all") },
                            ) { Text("在电脑上请求授权", fontSize = 12.sp) }
                            TextButton(onClick = { startSession() }) { Text("重新检测", color = Color.White, fontSize = 12.sp) }
                        }
                    }
                } else if (errorMessage != null) {
                    Column(
                        modifier = Modifier
                            .align(Alignment.Center)
                            .clip(RoundedCornerShape(16.dp))
                            .background(Color.Black.copy(alpha = 0.80f))
                            .border(0.5.dp, hairline, RoundedCornerShape(16.dp))
                            .padding(18.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Text(errorMessage.orEmpty(), color = Color.White, fontSize = 12.5.sp)
                        Button(onClick = { startSession() }) { Text("重试") }
                    }
                }
            }

            // Mode Switch Row
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    modifier = Modifier
                        .clip(CircleShape)
                        .background(deckSurface)
                        .border(0.6.dp, hairline, CircleShape)
                        .padding(3.dp),
                    horizontalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    Text(
                        text = "触控板",
                        color = if (trackpadMode) Color.White else Color.White.copy(alpha = 0.55f),
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier
                            .clip(CircleShape)
                            .background(if (trackpadMode) Color.White.copy(alpha = 0.16f) else Color.Transparent)
                            .clickable { trackpadMode = true }
                            .padding(horizontal = 12.dp, vertical = 5.dp),
                    )
                    Text(
                        text = "直触画面",
                        color = if (!trackpadMode) Color.White else Color.White.copy(alpha = 0.55f),
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier
                            .clip(CircleShape)
                            .background(if (!trackpadMode) Color.White.copy(alpha = 0.16f) else Color.Transparent)
                            .clickable { trackpadMode = false }
                            .padding(horizontal = 12.dp, vertical = 5.dp),
                    )
                }
                Spacer(modifier = Modifier.weight(1f))
                if (trackpadMode) {
                    val sensLabel = when (sensitivityLevel) {
                        0 -> "精细"
                        2 -> "快速"
                        else -> "标准"
                    }
                    Text(
                        text = sensLabel,
                        color = Color.White.copy(alpha = 0.85f),
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier
                            .padding(end = 6.dp)
                            .clip(CircleShape)
                            .background(deckSurface)
                            .border(0.6.dp, hairline, CircleShape)
                            .clickable { sensitivityLevel = (sensitivityLevel + 1) % 3 }
                            .padding(horizontal = 10.dp, vertical = 6.dp),
                    )
                }
                Text(
                    text = if (showShortcutBar) "收起键位" else "快捷键",
                    color = Color.White.copy(alpha = 0.8f),
                    fontSize = 11.5.sp,
                    fontWeight = FontWeight.Medium,
                    modifier = Modifier
                        .clip(CircleShape)
                        .background(deckSurface)
                        .border(0.6.dp, hairline, CircleShape)
                        .clickable { showShortcutBar = !showShortcutBar }
                        .padding(horizontal = 10.dp, vertical = 6.dp),
                )
            }

            // Precision Tactile Trackpad Deck (Trackpad mode)
            if (trackpadMode) {
                val sensitivityMul = when (sensitivityLevel) {
                    0 -> 0.72
                    2 -> 1.45
                    else -> 1.0
                }
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp)
                        .clip(RoundedCornerShape(18.dp))
                        .background(deckSurface)
                        .border(
                            width = if (isPadDragging || isDragLocked) 1.4.dp else 0.75.dp,
                            color = if (isPadDragging || isDragLocked) Color(0xFF0A84FF).copy(alpha = 0.9f) else hairline,
                            shape = RoundedCornerShape(18.dp),
                        ),
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(188.dp),
                    ) {
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxHeight()
                                .pointerInput(sensitivityMul) {
                                    var lastTapMs = 0L
                                    awaitEachGesture {
                                        val first = awaitFirstDown(requireUnconsumed = false)
                                        val startMs = System.currentTimeMillis()
                                        var armedForDoubleOrDrag = (startMs - lastTapMs) < 280L
                                        var dragging = false
                                        var maxPointers = 1
                                        var totalTravel = 0.0
                                        var lastCx = first.position.x.toDouble()
                                        var lastCy = first.position.y.toDouble()
                                        var lastTimeMs = startMs
                                        var lastFlushMs = startMs
                                        var pendingDx = 0.0
                                        var pendingDy = 0.0
                                        val densityScale = density.toDouble().coerceAtLeast(1.0)
                                        var longPressJob = scope.launch {
                                            delay(350L)
                                            if (!dragging && maxPointers == 1 && totalTravel < 7.0) {
                                                dragging = true
                                                armedForDoubleOrDrag = false
                                                isPadDragging = true
                                                sendJson(mapOf("type" to JsonValue.Text("mouseDown"), "button" to JsonValue.Text("left")))
                                            }
                                        }

                                        while (true) {
                                            val event = awaitPointerEvent()
                                            val pressed = event.changes.filter { it.pressed }
                                            if (pressed.isEmpty()) break
                                            maxPointers = maxOf(maxPointers, pressed.size)
                                            if (pressed.size >= 2) {
                                                armedForDoubleOrDrag = false
                                                longPressJob.cancel()
                                            }

                                            val cx = pressed.sumOf { it.position.x.toDouble() } / pressed.size
                                            val cy = pressed.sumOf { it.position.y.toDouble() } / pressed.size
                                            val dxPt = (cx - lastCx) / densityScale
                                            val dyPt = (cy - lastCy) / densityScale
                                            val stepDist = kotlin.math.hypot(dxPt, dyPt)
                                            totalTravel += stepDist
                                            val nowMs = System.currentTimeMillis()
                                            val dtSec = ((nowMs - lastTimeMs) / 1000.0).coerceIn(0.004, 0.08)

                                            if (totalTravel >= 7.0 && !dragging) {
                                                longPressJob.cancel()
                                            }

                                            if (pressed.size >= 2) {
                                                if (stepDist > 0.3) {
                                                    sendJson(
                                                        mapOf(
                                                            "type" to JsonValue.Text("scroll"),
                                                            "dx" to JsonValue.Number(dxPt * 2.2),
                                                            "dy" to JsonValue.Number(dyPt * 2.2),
                                                        ),
                                                    )
                                                }
                                            } else {
                                                if (armedForDoubleOrDrag && !dragging && totalTravel > 4.5) {
                                                    longPressJob.cancel()
                                                    dragging = true
                                                    armedForDoubleOrDrag = false
                                                    isPadDragging = true
                                                    sendJson(mapOf("type" to JsonValue.Text("mouseDown"), "button" to JsonValue.Text("left")))
                                                }
                                                val speed = stepDist / dtSec
                                                val gain = when {
                                                    speed < 110.0 -> 0.48
                                                    speed <= 480.0 -> {
                                                        val t = (speed - 110.0) / 370.0
                                                        0.48 + (2.35 - 0.48) * (t * t * (3.0 - 2.0 * t))
                                                    }
                                                    else -> minOf(3.4, 2.35 + (speed - 480.0) / 550.0)
                                                }
                                                val scale = gain * sensitivityMul * 1.35
                                                pendingDx += dxPt * scale
                                                pendingDy += dyPt * scale
                                                if (nowMs - lastFlushMs >= 8L) {
                                                    val sendX = kotlin.math.truncate(pendingDx)
                                                    val sendY = kotlin.math.truncate(pendingDy)
                                                    if (sendX != 0.0 || sendY != 0.0) {
                                                        pendingDx -= sendX
                                                        pendingDy -= sendY
                                                        lastFlushMs = nowMs
                                                        sendJson(
                                                            mapOf(
                                                                "type" to JsonValue.Text("move"),
                                                                "dxPx" to JsonValue.Number(sendX),
                                                                "dyPx" to JsonValue.Number(sendY),
                                                            ),
                                                        )
                                                    }
                                                }
                                            }
                                            lastCx = cx
                                            lastCy = cy
                                            lastTimeMs = nowMs
                                            pressed.forEach { it.consume() }
                                        }

                                        longPressJob.cancel()
                                        val endMs = System.currentTimeMillis()
                                        val finalX = kotlin.math.truncate(pendingDx)
                                        val finalY = kotlin.math.truncate(pendingDy)
                                        if (finalX != 0.0 || finalY != 0.0) {
                                            sendJson(
                                                mapOf(
                                                    "type" to JsonValue.Text("move"),
                                                    "dxPx" to JsonValue.Number(finalX),
                                                    "dyPx" to JsonValue.Number(finalY),
                                                ),
                                            )
                                        }

                                        val durationMs = endMs - startMs
                                        if (dragging) {
                                            isPadDragging = false
                                            sendJson(mapOf("type" to JsonValue.Text("mouseUp"), "button" to JsonValue.Text("left")))
                                        } else if (maxPointers == 2 && totalTravel < 10.0 && durationMs < 280L) {
                                            lastTapMs = 0L
                                            sendJson(mapOf("type" to JsonValue.Text("rightClick")))
                                        } else if (maxPointers == 1 && totalTravel < 8.0 && durationMs < 240L) {
                                            if (armedForDoubleOrDrag) {
                                                lastTapMs = 0L
                                                sendJson(mapOf("type" to JsonValue.Text("doubleClick")))
                                            } else {
                                                lastTapMs = endMs
                                                if (isDragLocked) {
                                                    isDragLocked = false
                                                    sendJson(mapOf("type" to JsonValue.Text("mouseUp"), "button" to JsonValue.Text("left")))
                                                } else {
                                                    sendJson(mapOf("type" to JsonValue.Text("click")))
                                                }
                                            }
                                        }
                                    }
                                },
                            contentAlignment = Alignment.Center,
                        ) {
                            if (isPadDragging || isDragLocked) {
                                Text(
                                    text = if (isDragLocked) "拖拽锁定中 · 轻点释放" else "拖拽中",
                                    color = Color(0xFF0A84FF),
                                    fontSize = 11.5.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    modifier = Modifier
                                        .align(Alignment.TopStart)
                                        .padding(10.dp)
                                        .clip(CircleShape)
                                        .background(Color(0xFF0A84FF).copy(alpha = 0.25f))
                                        .clickable {
                                            if (isDragLocked) {
                                                isDragLocked = false
                                                sendJson(mapOf("type" to JsonValue.Text("mouseUp"), "button" to JsonValue.Text("left")))
                                            }
                                        }
                                        .padding(horizontal = 10.dp, vertical = 4.dp),
                                )
                            } else if (cursorContextKind != "none") {
                                Row(
                                    modifier = Modifier
                                        .align(Alignment.TopCenter)
                                        .padding(top = 8.dp)
                                        .clip(CircleShape)
                                        .background(Color.Black.copy(alpha = 0.65f))
                                        .border(0.6.dp, hairline, CircleShape)
                                        .padding(horizontal = 6.dp, vertical = 4.dp),
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    when (cursorContextKind) {
                                        "textInput" -> {
                                            Text(
                                                text = if (cursorContextPassword) "密码输入" else "输入文字",
                                                color = Color.White,
                                                fontSize = 11.sp,
                                                fontWeight = FontWeight.SemiBold,
                                                modifier = Modifier
                                                    .clip(CircleShape)
                                                    .background(Color(0xFF0A84FF))
                                                    .clickable { showTextDialog = true }
                                                    .padding(horizontal = 9.dp, vertical = 3.dp),
                                            )
                                            Text(
                                                text = "粘贴",
                                                color = Color.White,
                                                fontSize = 11.sp,
                                                fontWeight = FontWeight.SemiBold,
                                                modifier = Modifier
                                                    .clip(CircleShape)
                                                    .background(Color.White.copy(alpha = 0.14f))
                                                    .clickable {
                                                        sendJson(
                                                            mapOf(
                                                                "type" to JsonValue.Text("key"),
                                                                "key" to JsonValue.Text("v"),
                                                                "modifiers" to JsonValue.Array(listOf(JsonValue.Text("cmd"))),
                                                            ),
                                                        )
                                                    }
                                                    .padding(horizontal = 9.dp, vertical = 3.dp),
                                            )
                                        }
                                        "textSelect" -> {
                                            Text(
                                                text = "划词选择",
                                                color = Color.White,
                                                fontSize = 11.sp,
                                                fontWeight = FontWeight.SemiBold,
                                                modifier = Modifier
                                                    .clip(CircleShape)
                                                    .background(Color(0xFF0A84FF))
                                                    .clickable {
                                                        isDragLocked = true
                                                        sendJson(mapOf("type" to JsonValue.Text("mouseDown"), "button" to JsonValue.Text("left")))
                                                    }
                                                    .padding(horizontal = 9.dp, vertical = 3.dp),
                                            )
                                            Text(
                                                text = "复制",
                                                color = Color.White,
                                                fontSize = 11.sp,
                                                fontWeight = FontWeight.SemiBold,
                                                modifier = Modifier
                                                    .clip(CircleShape)
                                                    .background(Color.White.copy(alpha = 0.14f))
                                                    .clickable {
                                                        sendJson(
                                                            mapOf(
                                                                "type" to JsonValue.Text("key"),
                                                                "key" to JsonValue.Text("c"),
                                                                "modifiers" to JsonValue.Array(listOf(JsonValue.Text("cmd"))),
                                                            ),
                                                        )
                                                    }
                                                    .padding(horizontal = 9.dp, vertical = 3.dp),
                                            )
                                        }
                                        "file" -> {
                                            Text(
                                                text = "打开",
                                                color = Color.White,
                                                fontSize = 11.sp,
                                                fontWeight = FontWeight.SemiBold,
                                                modifier = Modifier
                                                    .clip(CircleShape)
                                                    .background(Color(0xFF0A84FF))
                                                    .clickable { sendJson(mapOf("type" to JsonValue.Text("doubleClick"))) }
                                                    .padding(horizontal = 9.dp, vertical = 3.dp),
                                            )
                                            Text(
                                                text = "拖拽",
                                                color = Color.White,
                                                fontSize = 11.sp,
                                                fontWeight = FontWeight.SemiBold,
                                                modifier = Modifier
                                                    .clip(CircleShape)
                                                    .background(Color.White.copy(alpha = 0.14f))
                                                    .clickable {
                                                        isDragLocked = true
                                                        sendJson(mapOf("type" to JsonValue.Text("mouseDown"), "button" to JsonValue.Text("left")))
                                                    }
                                                    .padding(horizontal = 9.dp, vertical = 3.dp),
                                            )
                                            Text(
                                                text = "右键",
                                                color = Color.White,
                                                fontSize = 11.sp,
                                                fontWeight = FontWeight.SemiBold,
                                                modifier = Modifier
                                                    .clip(CircleShape)
                                                    .background(Color.White.copy(alpha = 0.14f))
                                                    .clickable { sendJson(mapOf("type" to JsonValue.Text("rightClick"))) }
                                                    .padding(horizontal = 9.dp, vertical = 3.dp),
                                            )
                                        }
                                        "button" -> {
                                            Text(
                                                text = if (cursorContextLabel.isBlank()) "点击" else "点击 · $cursorContextLabel",
                                                color = Color.White,
                                                fontSize = 11.sp,
                                                fontWeight = FontWeight.SemiBold,
                                                modifier = Modifier
                                                    .clip(CircleShape)
                                                    .background(Color(0xFF0A84FF))
                                                    .clickable { sendJson(mapOf("type" to JsonValue.Text("click"))) }
                                                    .padding(horizontal = 9.dp, vertical = 3.dp),
                                            )
                                        }
                                        "titleBar" -> {
                                            Text(
                                                text = "拖动窗口",
                                                color = Color.White,
                                                fontSize = 11.sp,
                                                fontWeight = FontWeight.SemiBold,
                                                modifier = Modifier
                                                    .clip(CircleShape)
                                                    .background(Color(0xFF0A84FF))
                                                    .clickable {
                                                        isDragLocked = true
                                                        sendJson(mapOf("type" to JsonValue.Text("mouseDown"), "button" to JsonValue.Text("left")))
                                                    }
                                                    .padding(horizontal = 9.dp, vertical = 3.dp),
                                            )
                                        }
                                    }
                                }
                            } else {
                                Text(
                                    text = "单指轻点/滑移 · 长按拖拽 · 双指滚动/右键",
                                    color = Color.White.copy(alpha = 0.30f),
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Medium,
                                )
                            }
                        }

                        Box(
                            modifier = Modifier
                                .width(0.6.dp)
                                .fillMaxHeight()
                                .background(hairline),
                        )

                        // Right-edge continuous scroll rail
                        Box(
                            modifier = Modifier
                                .width(38.dp)
                                .fillMaxHeight()
                                .background(Color.White.copy(alpha = 0.025f))
                                .pointerInput(Unit) {
                                    detectDragGestures { change, dragAmount ->
                                        change.consume()
                                        val dy = -dragAmount.y * 2.2
                                        if (kotlin.math.abs(dy) >= 1.0) {
                                            sendJson(
                                                mapOf(
                                                    "type" to JsonValue.Text("scroll"),
                                                    "dx" to JsonValue.Number(0.0),
                                                    "dy" to JsonValue.Number(dy.toDouble()),
                                                ),
                                            )
                                        }
                                    }
                                },
                            contentAlignment = Alignment.Center,
                        ) {
                            Text("⇅", color = Color.White.copy(alpha = 0.35f), fontSize = 13.sp)
                        }
                    }
                }
            }

            // Sleek macOS Keycap Strip
            if (showShortcutBar) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp)
                        .padding(bottom = 8.dp)
                        .clip(RoundedCornerShape(13.dp))
                        .background(deckSurface)
                        .border(0.6.dp, hairline, RoundedCornerShape(13.dp))
                        .horizontalScroll(rememberScrollState())
                        .padding(horizontal = 6.dp, vertical = 5.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    fun key(k: String, vararg mods: String) {
                        val map = linkedMapOf<String, JsonValue>(
                            "type" to JsonValue.Text("key"),
                            "key" to JsonValue.Text(k),
                        )
                        if (mods.isNotEmpty()) {
                            map["modifiers"] = JsonValue.Array(mods.map { JsonValue.Text(it) })
                        }
                        sendJson(map)
                    }
                    ShortcutChip("Esc") { key("esc") }
                    ShortcutChip("Tab") { key("tab") }
                    ShortcutChip("⌘C") { key("c", "cmd") }
                    ShortcutChip("⌘V") { key("v", "cmd") }
                    ShortcutChip("⌘Z") { key("z", "cmd") }
                    ShortcutChip("⌘S") { key("s", "cmd") }
                    ShortcutChip("⌘↵") { key("enter", "cmd") }
                    ShortcutChip("↵") { key("enter") }
                    ShortcutChip("⌫") { key("backspace") }
                    ShortcutChip("↑") { key("up") }
                    ShortcutChip("↓") { key("down") }
                    ShortcutChip("←") { key("left") }
                    ShortcutChip("→") { key("right") }
                }
            }
        }
    }

    if (showTextDialog) {
        AlertDialog(
            onDismissRequest = { showTextDialog = false },
            title = { Text("发送文本到电脑") },
            text = {
                OutlinedTextField(
                    value = textDraft,
                    onValueChange = { textDraft = it },
                    placeholder = { Text("输入文本…") },
                    modifier = Modifier.fillMaxWidth(),
                )
            },
            confirmButton = {
                TextButton(
                    enabled = textDraft.isNotEmpty(),
                    onClick = {
                        sendJson(mapOf("type" to JsonValue.Text("text"), "text" to JsonValue.Text(textDraft)))
                        textDraft = ""
                        showTextDialog = false
                    },
                ) { Text("发送") }
            },
            dismissButton = {
                TextButton(
                    enabled = textDraft.isNotEmpty(),
                    onClick = {
                        sendJson(mapOf("type" to JsonValue.Text("text"), "text" to JsonValue.Text(textDraft)))
                        sendJson(mapOf("type" to JsonValue.Text("key"), "key" to JsonValue.Text("enter")))
                        textDraft = ""
                        showTextDialog = false
                    },
                ) { Text("发送并回车") }
            },
        )
    }
}

@Composable
fun RemoteScreenMiniPreviewCard(
    origin: HostOrigin,
    accessToken: String,
    api: HostApi,
    onExpand: () -> Unit,
    onClose: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val decoder = remember { H264SurfaceDecoder() }
    val httpClient = remember {
        OkHttpClient.Builder()
            .pingInterval(15, TimeUnit.SECONDS)
            .readTimeout(0, TimeUnit.MILLISECONDS)
            .build()
    }

    var sources by remember { mutableStateOf<RemoteScreenSourcesResponse?>(null) }
    var activeSource by remember { mutableStateOf<RemoteScreenSource?>(null) }
    var sourceMenuExpanded by remember { mutableStateOf(false) }
    var isConnecting by remember { mutableStateOf(true) }
    var isConnected by remember { mutableStateOf(false) }
    var errorMessage by remember { mutableStateOf<String?>(null) }
    var needsScreenPermission by remember { mutableStateOf(false) }
    var accessibilityGranted by remember { mutableStateOf(true) }
    var requestingPermissions by remember { mutableStateOf(false) }
    var rttMs by remember { mutableStateOf<Int?>(null) }
    var fps by remember { mutableIntStateOf(0) }
    var webSocket by remember { mutableStateOf<WebSocket?>(null) }

    fun sendJson(fields: Map<String, JsonValue>) {
        webSocket?.send(JsonValue.Object(fields).encode())
    }

    fun connectWs(source: RemoteScreenSource?) {
        webSocket?.close(1000, "reconnect")
        webSocket = null
        decoder.reset()
        isConnecting = true
        errorMessage = null

        val isRelay = origin.resolve("").lowercase().let { it.contains("/t/") || it.startsWith("https://") }
        val wsUrl = api.remoteScreenWsUrl(
            origin = origin,
            sourceKind = source?.kind ?: "display",
            sourceId = source?.id,
            maxWidth = if (isRelay) 1280 else 1920,
            fps = if (isRelay) 60 else 90,
            bitrate = if (isRelay) 2_500_000 else 10_000_000,
        )
        val req = Request.Builder()
            .url(wsUrl)
            .header("Authorization", "Bearer $accessToken")
            .header(PairingClient.PROTOCOL_HEADER, PairingClient.CLIENT_PROTOCOL_VERSION)
            .build()

        var frameCount = 0
        var fpsWindowStart = System.currentTimeMillis()
        webSocket = httpClient.newWebSocket(
            req,
            object : WebSocketListener() {
                override fun onOpen(webSocket: WebSocket, response: Response) {
                    isConnected = true
                    isConnecting = false
                }

                override fun onMessage(webSocket: WebSocket, bytes: ByteString) {
                    val packet = RemoteScreenFramePacket.parse(bytes.toByteArray()) ?: return
                    decoder.decode(packet.payload, packet.width, packet.height, packet.isKeyframe)
                    frameCount += 1
                    val now = System.currentTimeMillis()
                    val elapsed = now - fpsWindowStart
                    if (elapsed >= 1000L) {
                        fps = ((frameCount * 1000.0) / elapsed).toInt()
                        frameCount = 0
                        fpsWindowStart = now
                    }
                }

                override fun onMessage(webSocket: WebSocket, text: String) {
                    val obj = runCatching { JsonValue.parse(text) as? JsonValue.Object }.getOrNull() ?: return
                    val type = (obj.value["type"] as? JsonValue.Text)?.value
                    if (type == "pong") {
                        val sent = (obj.value["ts"] as? JsonValue.Number)?.value?.toLong() ?: return
                        rttMs = (System.currentTimeMillis() - sent).toInt().coerceAtLeast(1)
                    }
                }

                override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                    isConnected = false
                    isConnecting = false
                    errorMessage = "远程画面连接已断开：${t.message.orEmpty()}"
                }

                override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                    isConnected = false
                }
            },
        )
    }

    fun startSession() {
        scope.launch {
            isConnecting = true
            errorMessage = null
            needsScreenPermission = false
            runCatching {
                withContext(Dispatchers.IO) { api.listRemoteScreenSources(origin, accessToken) }
            }.onSuccess { fetched ->
                sources = fetched
                accessibilityGranted = fetched.accessibilityGranted
                if (!fetched.screenRecordingGranted) {
                    isConnecting = false
                    needsScreenPermission = true
                    return@onSuccess
                }
                val initial = activeSource ?: fetched.displays.firstOrNull() ?: fetched.windows.firstOrNull()
                activeSource = initial
                connectWs(initial)
            }.onFailure { err ->
                isConnecting = false
                errorMessage = "无法获取远程屏幕源：${err.message.orEmpty()}"
            }
        }
    }

    fun requestHostPermissions(scopeName: String = "all") {
        scope.launch {
            requestingPermissions = true
            runCatching {
                withContext(Dispatchers.IO) {
                    api.requestRemoteScreenPermissions(origin, accessToken, scopeName)
                }
            }.onSuccess { (screenOk, accessOk) ->
                accessibilityGranted = accessOk
                if (screenOk && needsScreenPermission) {
                    startSession()
                }
            }
            requestingPermissions = false
        }
    }

    LaunchedEffect(Unit) { startSession() }

    LaunchedEffect(isConnected) {
        while (isActive && isConnected) {
            delay(2_000L)
            sendJson(
                mapOf(
                    "type" to JsonValue.Text("ping"),
                    "ts" to JsonValue.Number(System.currentTimeMillis().toDouble()),
                ),
            )
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            webSocket?.close(1000, "closed")
            webSocket = null
            decoder.releaseCodec()
        }
    }

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 6.dp)
            .height(204.dp)
            .clip(RoundedCornerShape(16.dp))
            .background(Color.Black)
            .border(1.dp, Color.White.copy(alpha = 0.14f), RoundedCornerShape(16.dp))
            .clickable(onClick = onExpand),
    ) {
        AndroidView(
            factory = { ctx ->
                SurfaceView(ctx).apply {
                    holder.addCallback(
                        object : SurfaceHolder.Callback {
                            override fun surfaceCreated(holder: SurfaceHolder) {
                                decoder.attachSurface(holder.surface)
                            }

                            override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) = Unit

                            override fun surfaceDestroyed(holder: SurfaceHolder) {
                                decoder.attachSurface(null)
                            }
                        },
                    )
                }
            },
            modifier = Modifier.fillMaxSize(),
        )

        // Top compact HUD
        Row(
            modifier = Modifier
                .align(Alignment.TopCenter)
                .fillMaxWidth()
                .padding(8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Box {
                Row(
                    modifier = Modifier
                        .clip(CircleShape)
                        .background(Color.Black.copy(alpha = 0.6f))
                        .clickable { sourceMenuExpanded = true }
                        .padding(horizontal = 8.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.DesktopWindows,
                        contentDescription = null,
                        tint = Color.White,
                        modifier = Modifier.size(13.dp),
                    )
                    Text(
                        text = activeSource?.displayTitle ?: "屏幕",
                        color = Color.White,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Icon(
                        imageVector = Icons.Rounded.KeyboardArrowDown,
                        contentDescription = null,
                        tint = Color.White.copy(alpha = 0.7f),
                        modifier = Modifier.size(12.dp),
                    )
                }
                DropdownMenu(
                    expanded = sourceMenuExpanded,
                    onDismissRequest = { sourceMenuExpanded = false },
                ) {
                    sources?.displays.orEmpty().forEach { src ->
                        DropdownMenuItem(
                            text = {
                                Column {
                                    Text(src.title, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    src.menuSubtitle?.let { sub ->
                                        Text(sub, fontSize = 11.sp, color = Color.Gray, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    }
                                }
                            },
                            onClick = {
                                sourceMenuExpanded = false
                                activeSource = src
                                connectWs(src)
                            },
                        )
                    }
                    sources?.windows.orEmpty().forEach { src ->
                        DropdownMenuItem(
                            text = {
                                Column {
                                    Text(src.appName, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    src.menuSubtitle?.let { sub ->
                                        Text(sub, fontSize = 11.sp, color = Color.Gray, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    }
                                }
                            },
                            onClick = {
                                sourceMenuExpanded = false
                                activeSource = src
                                connectWs(src)
                            },
                        )
                    }
                    DropdownMenuItem(
                        text = { Text("刷新窗口列表") },
                        onClick = {
                            sourceMenuExpanded = false
                            startSession()
                        },
                    )
                }
            }

            if (isConnected) {
                val statText = buildString {
                    rttMs?.let { append("${it}ms") }
                    if (fps > 0) {
                        if (isNotEmpty()) append(" · ")
                        append("${fps}fps")
                    }
                }
                if (statText.isNotEmpty()) {
                    Text(
                        text = statText,
                        color = Color.White.copy(alpha = 0.9f),
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Medium,
                        modifier = Modifier
                            .clip(CircleShape)
                            .background(Color.Black.copy(alpha = 0.6f))
                            .padding(horizontal = 7.dp, vertical = 3.dp),
                    )
                }
            }

            Spacer(modifier = Modifier.weight(1f))

            Icon(
                imageVector = Icons.Rounded.OpenInFull,
                contentDescription = "放大全屏",
                tint = Color.White,
                modifier = Modifier
                    .clip(CircleShape)
                    .background(Color.Black.copy(alpha = 0.6f))
                    .clickable(onClick = onExpand)
                    .padding(6.dp)
                    .size(15.dp),
            )

            Icon(
                imageVector = Icons.Rounded.Close,
                contentDescription = "关闭小窗",
                tint = Color.White,
                modifier = Modifier
                    .clip(CircleShape)
                    .background(Color.Black.copy(alpha = 0.6f))
                    .clickable(onClick = onClose)
                    .padding(6.dp)
                    .size(15.dp),
            )
        }

        // Loading / Error states
        if (isConnecting && errorMessage == null) {
            CircularProgressIndicator(
                color = Color.White,
                modifier = Modifier
                    .align(Alignment.Center)
                    .size(24.dp),
                strokeWidth = 2.5.dp,
            )
        } else if (errorMessage != null) {
            Column(
                modifier = Modifier
                    .align(Alignment.Center)
                    .padding(horizontal = 16.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(
                    text = errorMessage.orEmpty(),
                    color = Color.White,
                    fontSize = 12.sp,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                TextButton(onClick = { startSession() }) {
                    Text("重试", color = Color.White, fontSize = 12.sp)
                }
            }
        }

        // Bottom tap-to-expand hint
        if (isConnected && errorMessage == null) {
            Text(
                text = "点按放大操控",
                color = Color.White.copy(alpha = 0.85f),
                fontSize = 10.sp,
                fontWeight = FontWeight.Medium,
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(8.dp)
                    .clip(CircleShape)
                    .background(Color.Black.copy(alpha = 0.55f))
                    .padding(horizontal = 8.dp, vertical = 3.dp),
            )
        }
    }
}

@Composable
private fun ShortcutChip(label: String, onClick: () -> Unit) {
    Text(
        text = label,
        color = Color.White.copy(alpha = 0.92f),
        fontSize = 12.sp,
        fontWeight = FontWeight.SemiBold,
        modifier = Modifier
            .clip(RoundedCornerShape(8.dp))
            .background(Color(0xFF202227))
            .border(0.5.dp, Color.White.copy(alpha = 0.12f), RoundedCornerShape(8.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 11.dp, vertical = 6.dp),
    )
}
