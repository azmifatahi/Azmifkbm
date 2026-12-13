package com.hidbridge.app.ir

/**
 * IR protocols understood by [IrEncoder]. Frequencies follow the Flipper
 * Zero encoder/decoder reference (lib/infrared) and the vetted Android
 * implementations the brand tables were captured against.
 */
enum class IrProtocol(val frequency: Int) {
    /** Standard NEC: frame [addr, ~addr, cmd, ~cmd],8 kHz-class38 kHz carrier. */
    NEC(38_000),

    /** NEC with a16-bit address: frame [alo, ahi, clo, chi] exactly as stored. */
    NEC_EXT(38_000),

    /** Samsung32: frame [custom, custom, cmd, ~cmd],4500/4500 header. */
    SAMSUNG32(38_000),

    /** Sony SIRC12:7-bit command then5-bit device,40 kHz. */
    SIRC12(40_000),

    /** Philips RC6 mode0,36 kHz. */
    RC6(36_000),

    /** Panasonic Kaseikyo48-bit,36.7 kHz. */
    KASEIKYO(36_700),
}

/** Buttons of the on-screen IR remote. */
enum class IrKey(val label: String) {
    POWER("طاقة"),
    SOURCE("مصدر"),
    MUTE("كتم"),
    VOL_UP("صوت +"),
    VOL_DOWN("صوت −"),
    CH_UP("قناة +"),
    CH_DOWN("قناة −"),
    DIGIT0("0"),
    DIGIT1("1"),
    DIGIT2("2"),
    DIGIT3("3"),
    DIGIT4("4"),
    DIGIT5("5"),
    DIGIT6("6"),
    DIGIT7("7"),
    DIGIT8("8"),
    DIGIT9("9"),
    OK("موافق"),
    UP("↑"),
    DOWN("↓"),
    LEFT("←"),
    RIGHT("→"),
    BACK("رجوع"),
    MENU("قائمة"),
    HOME("رئيسية"),
}

/** Result of encoding: carrier frequency (Hz) + alternating on/off pattern (µs). */
data class EncodedIr(val frequency: Int, val pattern: IntArray)

object IrEncoder {

    fun encode(signal: IrSignal): EncodedIr {
        val freq = signal.protocol.frequency
        val pattern = when (signal.protocol) {
            IrProtocol.NEC -> {
                val a = signal.a and 0xFF
                val c = signal.b and 0xFF
                pdwm(9000, 4500, 560, 1690, 560, 560, intArrayOf(a, a.inv(), c, c.inv()))
            }
            IrProtocol.NEC_EXT -> pdwm(
                9000, 4500, 560, 1690, 560, 560,
                intArrayOf(signal.a and 0xFF, (signal.a shr 8) and 0xFF,
                    signal.b and 0xFF, (signal.b shr 8) and 0xFF)
            )
            IrProtocol.SAMSUNG32 -> {
                val a = signal.a and 0xFF
                val c = signal.b and 0xFF
                pdwm(4500, 4500, 500, 1560, 520, 500, intArrayOf(a, a, c, c.inv()))
            }
            IrProtocol.SIRC12 -> sirc12(signal.b and 0x7F, signal.a and 0x1F)
            IrProtocol.RC6 -> rc6(signal.a and 0xFF, signal.b and 0xFF)
            IrProtocol.KASEIKYO -> kaseikyo(signal.a, signal.b)
        }
        return EncodedIr(freq, pattern)
    }

    /** Structural validity per the Android ConsumerIrService constraints. */
    fun isValid(encoded: EncodedIr): Boolean {
        if (encoded.frequency !in 30_000..60_000) return false
        val p = encoded.pattern
        if (p.isEmpty() || p.size > 2_000) return false
        var total = 0L
        for (slice in p) {
            if (slice <= 0) return false
            total += slice
        }
        return total <= 2_000_000L
    }

    // ------------------------------------------------------------------
    // Protocol encoders — all patterns start with a mark (carrier on).
    // ------------------------------------------------------------------

    /** Pulse-distance-width frame: header + LSB-first bytes + stop mark. */
    private fun pdwm(
        headerMark: Int, headerSpace: Int,
        bitMark: Int, oneSpace: Int, zeroSpace: Int,
        stopMark: Int,
        bytes: IntArray,
    ): IntArray {
        val pat = ArrayList<Int>(2 + bytes.size * 16 + 1)
        pat.add(headerMark)
        pat.add(headerSpace)
        for (b in bytes) {
            for (i in 0 until 8) {
                pat.add(bitMark)
                pat.add(if (((b shr i) and 1) == 1) oneSpace else zeroSpace)
            }
        }
        pat.add(stopMark)
        return pat.toIntArray()
    }

    /** Sony SIRC12:7-bit command (LSB first) then5-bit device, space after each bit. */
    private fun sirc12(command7: Int, device5: Int): IntArray {
        val pat = ArrayList<Int>(26)
        pat.add(2400)
        pat.add(600)
        for (i in 0 until 7) {
            pat.add(if (((command7 shr i) and 1) == 1) 1200 else 600)
            pat.add(600)
        }
        for (i in 0 until 5) {
            pat.add(if (((device5 shr i) and 1) == 1) 1200 else 600)
            pat.add(600)
        }
        return pat.toIntArray()
    }

    /**
     * Philips RC6 mode0 — bit layout and Manchester run-length encoding ported
     * verbatim from the vetted Android reference (FabledIndiaGames IrCore):
     * start1000 +8 address +8 command, half-bit444 µs.
     */
    private fun rc6(address8: Int, command8: Int): IntArray {
        val bits = ArrayList<Int>(21)
        bits.add(1); bits.add(0); bits.add(0); bits.add(0)
        for (i in 7 downTo 0) bits.add((address8 shr i) and 1)
        for (i in 7 downTo 0) bits.add((command8 shr i) and 1)
        val levels = ArrayList<Int>(bits.size * 2)
        for (b in bits) {
            if (b == 1) { levels.add(0); levels.add(1) } else { levels.add(1); levels.add(0) }
        }
        val pat = ArrayList<Int>(45)
        pat.add(2666)
        pat.add(1333)
        var cur = levels[0]
        var count = 1
        for (i in 1 until levels.size) {
            if (levels[i] == cur) {
                count++
            } else {
                pat.add(count * 444)
                cur = levels[i]
                count =1
            }
        }
        pat.add(count * 444)
        return pat.toIntArray()
    }

    /**
     * Panasonic Kaseikyo48 — address/command fields follow the Flipper
     * representation (address = id<<24 | vendor<<8 | genre1<<4 | genre2,
     * command = the10-bit data field); parities are recomputed exactly like
     * infrared_encoder_kaseikyo.c.
     */
    private fun kaseikyo(address: Int, command: Int): IntArray {
        val id = (address shr 24) and 0x3
        val vendor = (address shr 8) and 0xFFFF
        val genre1 = (address shr 4) and 0xF
        val genre2 = address and 0xF
        val d0 = vendor and 0xFF
        val d1 = (vendor shr 8) and 0xFF
        var parity = d0 xor d1
        parity = (parity and 0xF) xor (parity shr 4)
        val d2 = (parity and 0xF) or (genre1 shl 4)
        val d3 = (genre2 and 0xF) or ((command and 0xF) shl 4)
        val d4 = ((id and 0x3) shl 6) or ((command shr 4) and 0xFF)
        val d5 = d2 xor d3 xor d4
        return pdwm(3488, 1734, 434, 1275, 433, 434, intArrayOf(d0, d1, d2, d3, d4, d5))
    }
}

/**
 * "اختبار تلقائي" — walks every distinct power code (brand tables first,
 * then universal fallbacks) so the user can point the phone at an unknown
 * TV and stop when it reacts. One signal every ~1.3 s.
 */
object IrSweep {
    val ITEMS: List<Pair<String, IrSignal>> = buildList {
        val seen = mutableSetOf<IrSignal>()
        for (brand in IrBrands.ALL) {
            val power = brand.signals[IrKey.POWER] ?: continue
            if (seen.add(power)) add(brand.name to power)
        }
        val extras = listOf(
            "سامسونج (32 عام)" to IrSignal(IrProtocol.SAMSUNG32, 7, 2),
            "LG عام" to IrSignal(IrProtocol.NEC, 0x04, 0x08),
            "TCL/هايسنس/سكايورث" to IrSignal(IrProtocol.NEC, 0x00, 69),
            "TCL بديل" to IrSignal(IrProtocol.NEC, 0x02, 69),
            "شارب/توشيبا" to IrSignal(IrProtocol.NEC, 0x01, 69),
            "شاومي بديل" to IrSignal(IrProtocol.NEC_EXT, 0x310A, 0xBB45),
            "سوني" to IrSignal(IrProtocol.SIRC12, 1, 21),
            "فيليبس RC6" to IrSignal(IrProtocol.RC6, 0, 12),
            "هاير" to IrSignal(IrProtocol.NEC, 0x04, 69),
        )
        for ((name, signal) in extras) {
            if (seen.add(signal)) add(name to signal)
        }
    }
}
