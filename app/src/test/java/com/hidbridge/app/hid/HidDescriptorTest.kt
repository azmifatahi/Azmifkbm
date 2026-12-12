package com.hidbridge.app.hid

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Locks the wire format of the three composite HID reports so a refactor
 * can never silently change what hosts receive.
 */
class HidDescriptorTest {

    @Test
    fun keyboardReportLayout() {
        val report = HidDescriptor.keyboardReport(HidDescriptor.MOD_LEFT_SHIFT, intArrayOf(0x04))
        assertEquals(8, report.size)
        assertEquals(HidDescriptor.MOD_LEFT_SHIFT, report[0].toInt() and 0xFF)
        assertEquals(0, report[1].toInt())                 // reserved byte
        assertEquals(0x04, report[2].toInt() and 0xFF)     // first key slot
        // Remaining key slots are zero-padded.
        for (i in 3 until 8) assertEquals(0, report[i].toInt())
    }

    @Test
    fun keyboardReportPadsToSixKeys() {
        val report = HidDescriptor.keyboardReport(
            0,
            intArrayOf(0x04, 0x05, 0x06, 0x07, 0x08, 0x09)
        )
        assertEquals(0x09, report[7].toInt() and 0xFF)
        // A 7th key is silently dropped (HID keyboard slot limit).
        val over = HidDescriptor.keyboardReport(0, IntArray(7) { 0x04 })
        assertEquals(8, over.size)
    }

    @Test
    fun mouseReportClampsMovementAndWheel() {
        val report = HidDescriptor.mouseReport(HidDescriptor.MOUSE_LEFT, -300, 500, -5)
        assertEquals(4, report.size)
        assertEquals(HidDescriptor.MOUSE_LEFT, report[0].toInt() and 0xFF)
        assertEquals(-127, report[1].toInt())   // clamped
        assertEquals(127, report[2].toInt())    // clamped
        assertEquals(-5, report[3].toInt())
    }

    @Test
    fun consumerReportIsLittleEndianFourBytes() {
        assertArrayEquals(
            byteArrayOf(0x05, 0x01, 0x00, 0x00),
            HidDescriptor.consumerReport(0x0105)
        )
        assertArrayEquals(
            byteArrayOf(0x01, 0x00, 0x00, 0x00),
            HidDescriptor.consumerBit(HidDescriptor.Consumer.VOLUME_UP)
        )
        assertArrayEquals(
            byteArrayOf(0x00, 0x01, 0x00, 0x00),
            HidDescriptor.consumerBit(8)
        )
        // Third byte carries the TV bits (channel / brightness ≥16 … power/info).
        assertArrayEquals(
            byteArrayOf(0x00, 0x00, 0x01, 0x00),
            HidDescriptor.consumerBit(HidDescriptor.Consumer.CHANNEL_UP)
        )
        assertArrayEquals(
            byteArrayOf(0x00, 0x00, 0x10, 0x00),   // bit20
            HidDescriptor.consumerBit(HidDescriptor.Consumer.POWER)
        )
        assertArrayEquals(
            byteArrayOf(0x00, 0x00, 0x40, 0x00),   // bit22
            HidDescriptor.consumerBit(HidDescriptor.Consumer.VIDEO_NEXT)
        )
        // Settings (bit23) sits at the top of the third byte.
        assertArrayEquals(
            byteArrayOf(0x00, 0x00, (0x80).toByte(), 0x00),
            HidDescriptor.consumerBit(HidDescriptor.Consumer.SETTINGS)
        )
        assertArrayEquals(
            byteArrayOf(0x00, 0x00, 0x20, 0x00),   // bit21 info
            HidDescriptor.consumerBit(HidDescriptor.Consumer.INFO)
        )
    }

    @Test
    fun descriptorDeclaresExactlyThreeReportIds() {
        val d = HidDescriptor.DESCRIPTOR
        assertTrue("descriptor too small: ${d.size}", d.size > 150)
        var reportIds = 0
        for (b in d) if (b == 0x85.toByte()) reportIds++
        assertEquals("expected Report ID items for keyboard/mouse/consumer", 3, reportIds)
        assertTrue(d.contains(HidDescriptor.REPORT_ID_KEYBOARD.toByte()))
        assertTrue(d.contains(HidDescriptor.REPORT_ID_MOUSE.toByte()))
        assertTrue(d.contains(HidDescriptor.REPORT_ID_CONSUMER.toByte()))
    }

    @Test
    fun reportSizesMatchDescriptor() {
        assertEquals(8, HidDescriptor.KEYBOARD_REPORT_SIZE)
        assertEquals(4, HidDescriptor.MOUSE_REPORT_SIZE)
        assertEquals(4, HidDescriptor.CONSUMER_REPORT_SIZE)
        assertEquals(8, HidDescriptor.keyboardReport(0, intArrayOf()).size)
        assertEquals(4, HidDescriptor.mouseReport(0, 1, 1, 1).size)
        assertEquals(4, HidDescriptor.consumerReport(0).size)
    }
}
