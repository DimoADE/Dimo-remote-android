package dev.vibex.companion

import java.nio.ByteBuffer
import java.nio.ByteOrder

data class RemoteScreenSource(
    val id: String,
    val kind: String,
    val title: String,
    val appName: String,
    val width: Int,
    val height: Int,
    val x: Double,
    val y: Double,
) {
    val isDisplay: Boolean get() = kind == "display"
    val displayTitle: String get() = when {
        isDisplay -> title.ifBlank { "显示器" }
        title.isBlank() || title.equals(appName, ignoreCase = true) -> appName
        else -> "$appName · $title"
    }
    val menuSubtitle: String? get() = when {
        isDisplay -> if (width > 0 && height > 0) "$width × $height" else null
        title.isBlank() || title.equals(appName, ignoreCase = true) -> null
        else -> title
    }
}

data class RemoteScreenSourcesResponse(
    val screenRecordingGranted: Boolean,
    val accessibilityGranted: Boolean,
    val displays: List<RemoteScreenSource>,
    val windows: List<RemoteScreenSource>,
)

data class RemoteScreenFramePacket(
    val version: Int,
    val codec: Int,
    val isKeyframe: Boolean,
    val width: Int,
    val height: Int,
    val seq: Long,
    val timestampMs: Long,
    val payload: ByteArray,
) {
    companion object {
        const val HEADER_LEN = 26

        fun parse(bytes: ByteArray): RemoteScreenFramePacket? {
            if (bytes.size <= HEADER_LEN) return null
            if (bytes[0] != 0x44.toByte() || bytes[1] != 0x53.toByte()) return null
            val version = bytes[2].toInt() and 0xFF
            if (version != 1) return null
            val codec = bytes[3].toInt() and 0xFF
            val flags = bytes[4].toInt() and 0xFF
            val buf = ByteBuffer.wrap(bytes, 6, 20).order(ByteOrder.BIG_ENDIAN)
            val width = buf.short.toInt() and 0xFFFF
            val height = buf.short.toInt() and 0xFFFF
            val seq = buf.int.toLong() and 0xFFFFFFFFL
            val tsMs = buf.long
            val payloadLen = buf.int
            if (payloadLen <= 0 || bytes.size < HEADER_LEN + payloadLen) return null
            val payload = bytes.copyOfRange(HEADER_LEN, HEADER_LEN + payloadLen)
            return RemoteScreenFramePacket(
                version = version,
                codec = codec,
                isKeyframe = (flags and 1) != 0,
                width = width,
                height = height,
                seq = seq,
                timestampMs = tsMs,
                payload = payload,
            )
        }
    }
}
