package com.hidbridge.app.wifi

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream

/**
 * Round-trip tests for the hand-rolled protobuf wire codec and the
 * varint-length framing used by the Android TV Remote v2 protocol.
 */
class ProtoCodecTest {

    @Test
    fun varintFieldRoundTrip() {
        val bytes = ProtoWriter()
            .varint(1, 300)
            .varint(2, 1L)
            .toByteArray()
        val fields = parseProto(bytes)
        assertEquals(2, fields.size)
        assertEquals(ProtoField.Varint(1, 300L), fields[0])
        assertEquals(ProtoField.Varint(2, 1L), fields[1])
    }

    @Test
    fun lengthDelimitedFieldRoundTrip() {
        val bytes = ProtoWriter()
            .string(2, "مرحبا بالعالم")
            .toByteArray()
        val fields = parseProto(bytes)
        assertEquals(1, fields.size)
        val len = fields[0] as ProtoField.Len
        assertEquals(2, len.field)
        assertArrayEquals("مرحبا بالعالم".toByteArray(Charsets.UTF_8), len.data)
    }

    @Test
    fun nestedMessageRoundTrip() {
        val bytes = ProtoWriter()
            .message(3) {
                varint(1, 7)
                string(2, "atvremote")
            }
            .toByteArray()
        val fields = parseProto(bytes)
        assertEquals(1, fields.size)
        val outer = fields[0] as ProtoField.Len
        assertEquals(3, outer.field)
        val inner = parseProto(outer.data)
        assertEquals(ProtoField.Varint(1, 7L), inner[0])
        assertEquals("atvremote", String((inner[1] as ProtoField.Len).data, Charsets.UTF_8))
    }

    @Test
    fun varintEncodesMultiByteValues() {
        // 300 = 0x12C → 0xAC 0x02 (protobuf varint)
        val bytes = ProtoWriter().varint(1, 300).toByteArray()
        assertEquals(0xAC.toByte(), bytes[1])
        assertEquals(0x02.toByte(), bytes[2])
    }

    @Test
    fun framingRoundTrip() {
        val payload = byteArrayOf(0x0A, 0x10, 0x7F, 0x00, 0x55.toByte())
        val out = ByteArrayOutputStream()
        writeFramed(out, payload)
        val framed = out.toByteArray()
        // Length prefix (5) then payload.
        assertEquals(5, framed[0].toInt())
        val read = readFramed(ByteArrayInputStream(framed))
        assertArrayEquals(payload, read)
    }

    @Test
    fun framingHandlesLargePayloads() {
        val payload = ByteArray(5_000) { (it % 251).toByte() }
        val out = ByteArrayOutputStream()
        writeFramed(out, payload)
        val read = readFramed(ByteArrayInputStream(out.toByteArray()))
        assertArrayEquals(payload, read)
    }

    @Test
    fun framingReturnsNullAtEof() {
        assertNull(readFramed(ByteArrayInputStream(ByteArray(0))))
    }

    @Test
    fun framedMessagesReadSequentially() {
        val out = ByteArrayOutputStream()
        writeFramed(out, ProtoWriter().varint(1, 1).toByteArray())
        writeFramed(out, ProtoWriter().varint(1, 2).toByteArray())
        val input = ByteArrayInputStream(out.toByteArray())
        val first = parseProto(readFramed(input)!!)
        val second = parseProto(readFramed(input)!!)
        assertEquals(1L, (first[0] as ProtoField.Varint).value)
        assertEquals(2L, (second[0] as ProtoField.Varint).value)
        assertNull(readFramed(input))
    }

    @Test
    fun tvRemotePingShapeMatchesProtocol() {
        // remote_ping_request echoes field 1 (int64 val) inside message 9.
        val request = ProtoWriter().message(9) { varint(1, 4242L) }.toByteArray()
        val parsed = parseProto(request)
        assertEquals(1, parsed.size)
        val msg = parsed[0] as ProtoField.Len
        assertEquals(9, msg.field)
        val inner = parseProto(msg.data)
        assertTrue(inner[0] is ProtoField.Varint)
        assertEquals(4242L, (inner[0] as ProtoField.Varint).value)
    }
}
