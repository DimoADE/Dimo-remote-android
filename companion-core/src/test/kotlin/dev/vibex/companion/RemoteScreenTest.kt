package dev.vibex.companion

import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class RemoteScreenTest {
    @Test
    fun parsesValidRemoteScreenFramePacket() {
        val payload = byteArrayOf(0x00, 0x00, 0x00, 0x01, 0x67, 0x42, 0x00, 0x1F)
        val raw = ByteArray(RemoteScreenFramePacket.HEADER_LEN + payload.size)
        raw[0] = 0x44
        raw[1] = 0x53
        raw[2] = 1
        raw[3] = 1
        raw[4] = 1
        ByteBuffer.wrap(raw, 6, 20).order(ByteOrder.BIG_ENDIAN).apply {
            putShort(1280)
            putShort(720)
            putInt(9)
            putLong(1_700_000_000_000L)
            putInt(payload.size)
        }
        payload.copyInto(raw, RemoteScreenFramePacket.HEADER_LEN)

        val parsed = RemoteScreenFramePacket.parse(raw)
        assertNotNull(parsed)
        assertEquals(1280, parsed.width)
        assertEquals(720, parsed.height)
        assertEquals(9L, parsed.seq)
        assertTrue(parsed.isKeyframe)
        assertEquals(payload.size, parsed.payload.size)

        raw[0] = 0x00
        assertNull(RemoteScreenFramePacket.parse(raw))
    }
}
