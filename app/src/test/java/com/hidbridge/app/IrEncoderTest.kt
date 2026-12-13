package com.hidbridge.app.ir

import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Encoder + brand database integrity. Patterns follow the Flipper Zero
 * infrared encoder/decoder reference; validity mirrors Android's
 * ConsumerIrService constraints (positive slices, <2 s, ≤2000 elements).
 */
class IrEncoderTest {

    private fun assertValid(encoded: EncodedIr, context: String) {
        assertTrue("$context: frequency out of range", encoded.frequency in 30_000..60_000)
        assertTrue("$context: empty pattern", encoded.pattern.isNotEmpty())
        assertTrue("$context: too many slices", encoded.pattern.size <= 2_000)
        var total = 0L
        for (slice in encoded.pattern) {
            assertTrue("$context: non-positive slice $slice", slice > 0)
            total += slice
        }
        assertTrue("$context: pattern too long ($total µs)", total <= 2_000_000L)
        assertTrue("$context: IrEncoder.isValid disagrees", IrEncoder.isValid(encoded))
    }

    @Test
    fun necStandardHas67SlicesAndCorrectHeader() {
        // LG-style NEC: address0x20 (bytes20 DF), command0x10 (bytes10 EF).
        val encoded = IrEncoder.encode(IrSignal(IrProtocol.NEC, 0x20, 0x10))
        assertValid(encoded, "NEC")
        assertTrue("NEC frequency", encoded.frequency == 38_000)
        assertTrue("NEC size", encoded.pattern.size == 67)
        assertTrue("NEC header mark", encoded.pattern[0] == 9000)
        assertTrue("NEC header space", encoded.pattern[1] == 4500)
        assertTrue("NEC first bit mark", encoded.pattern[2] == 560)
        // Bit0 of address0x20 is0 → zero-space560.
        assertTrue("NEC bit0 space", encoded.pattern[3] == 560)
        // Bit5 of address0x20 is1 → one-space1690 (bits are LSB first).
        assertTrue("NEC bit5 space", encoded.pattern[13] == 1690)
        assertTrue("NEC stop mark", encoded.pattern[66] == 560)
    }

    @Test
    fun necExtTransmitsAddressAndCommandBytesAsStored() {
        // Xiaomi-style NECext: address0x5AA5 (bytes A5 5A), command0x15 (15 00).
        val encoded = IrEncoder.encode(IrSignal(IrProtocol.NEC_EXT, 0x5AA5, 0x15))
        assertValid(encoded, "NEC_EXT")
        assertTrue("NEC_EXT size", encoded.pattern.size == 67)
        // First data byte =0xA5 → LSB0=1 → one-space.
        assertTrue("NEC_EXT byte0 bit0", encoded.pattern[3] == 1690)
        // Third data byte =0x15 → LSB0=1.
        assertTrue("NEC_EXT byte2 bit0", encoded.pattern[35] == 1690)
        // Fourth byte =0x00 → all zero spaces.
        assertTrue("NEC_EXT byte3 bit7", encoded.pattern[65] == 560)
    }

    @Test
    fun samsung32UsesEqualCustomBytesAndInverseCommand() {
        // Real Samsung remote: address7, command2 → bytes [07,07,02,FD].
        val encoded = IrEncoder.encode(IrSignal(IrProtocol.SAMSUNG32, 7, 2))
        assertValid(encoded, "SAMSUNG32")
        assertTrue("Samsung frequency", encoded.frequency == 38_000)
        assertTrue("Samsung size", encoded.pattern.size == 67)
        assertTrue("Samsung header", encoded.pattern[0] == 4500 && encoded.pattern[1] == 4500)
        // First data bit comes from byte07 → bit0=1 → one-space1560.
        assertTrue("Samsung bit0", encoded.pattern[3] == 1560)
        // Byte3 = ~02 = FD → bit0=1 → one-space1560 (inverse of command's bit0=0).
        assertTrue("Samsung inverse bit0", encoded.pattern[51] == 1560)
        assertTrue("Samsung stop", encoded.pattern[66] == 500)
    }

    @Test
    fun sirc12SendsSevenCommandBitsThenFiveDeviceBits() {
        // Sony universal code: device1, command21.
        val encoded = IrEncoder.encode(IrSignal(IrProtocol.SIRC12, 1, 21))
        assertValid(encoded, "SIRC12")
        assertTrue("SIRC frequency", encoded.frequency == 40_000)
        assertTrue("SIRC size", encoded.pattern.size == 26)
        assertTrue("SIRC header", encoded.pattern[0] == 2400 && encoded.pattern[1] == 600)
        // Command21 bit0=1 → long mark.
        assertTrue("SIRC cmd bit0", encoded.pattern[2] == 1200)
        // Command21 bit1=0 → short mark.
        assertTrue("SIRC cmd bit1", encoded.pattern[4] == 600)
        // Ends with the space after the last device bit.
        assertTrue("SIRC trailing space", encoded.pattern[25] == 600)
    }

    @Test
    fun rc6IsManchesterWith444MicrosecondRuns() {
        val encoded = IrEncoder.encode(IrSignal(IrProtocol.RC6, 0, 12))
        assertValid(encoded, "RC6")
        assertTrue("RC6 frequency", encoded.frequency == 36_000)
        assertTrue("RC6 header", encoded.pattern[0] == 2666 && encoded.pattern[1] == 1333)
        assertTrue("RC6 run count", encoded.pattern.size in 25..50)
        for (i in 2 until encoded.pattern.size) {
            assertTrue("RC6 run[$i]=${encoded.pattern[i]}", encoded.pattern[i] % 444 == 0)
            assertTrue("RC6 run[$i] positive", encoded.pattern[i] > 0)
        }
    }

    @Test
    fun kaseikyoHas6BytesAnd99Slices() {
        val encoded = IrEncoder.encode(IrSignal(IrProtocol.KASEIKYO, 0x40041234, 0x0001))
        assertValid(encoded, "KASEIKYO")
        assertTrue("Kaseikyo frequency", encoded.frequency == 36_700)
        assertTrue("Kaseikyo size", encoded.pattern.size == 99)
        assertTrue("Kaseikyo header", encoded.pattern[0] == 3488 && encoded.pattern[1] == 1734)
        assertTrue("Kaseikyo stop", encoded.pattern[98] == 434)
    }

    @Test
    fun everyProtocolFrequencyIsTransmittable() {
        for (protocol in IrProtocol.entries) {
            assertTrue(protocol.name, protocol.frequency in 30_000..60_000)
        }
    }

    @Test
    fun brandDatabaseIsUsable() {
        assertTrue("no brands", IrBrands.ALL.isNotEmpty())
        var signals = 0
        for (brand in IrBrands.ALL) {
            assertTrue("${brand.name}: missing POWER", brand.signals.containsKey(IrKey.POWER))
            assertTrue("${brand.name}: no keys", brand.signals.isNotEmpty())
            for ((key, signal) in brand.signals) {
                val encoded = IrEncoder.encode(signal)
                assertValid(encoded, "${brand.name}/${key.label}")
                signals++
            }
        }
        assertTrue("too few signals ($signals)", signals >= 400)
    }

    @Test
    fun sweepCoversDistinctPowerSignals() {
        val items = IrSweep.ITEMS
        assertTrue("empty sweep", items.isNotEmpty())
        val signals = items.map { it.second }
        assertTrue("duplicate sweep signals", signals.size == signals.toSet().size)
        for ((name, signal) in items) {
            assertValid(IrEncoder.encode(signal), "sweep/$name")
        }
        // Brand codes must come first so a branded TV is found quickly.
        assertTrue("sweep should start with a brand", items.first().first != "سامسونج (32 عام)")
    }
}
