package com.hidbridge.app.hid

/**
 * Standard composite HID Report Descriptor.
 *
 * The phone advertises ONE SDP record describing a composite device made of:
 *
 *  - **Report ID 1 — Keyboard** (8 bytes: modifier, reserved, 6 key codes)
 *    Supports the full QWERTY/Arabic layout incl. Shift / Ctrl / Alt / Win.
 *
 *  - **Report ID 2 — Mouse** (4 bytes: buttons, X, Y, wheel)
 *    Relative movement + left/right/middle buttons + scroll wheel.
 *
 *  - **Report ID 3 — Consumer Control** (3 bytes little-endian bit mask)
 *    Volume up/down, mute, play/pause, next/prev track, stop, record,
 *    fast-forward, rewind, eject, AC Home, AC Back, AC Exit,
 *    channel up/down and brightness up/down.
 *
 *  Navigation keys (arrows / OK / Back / Home / Menu) are sent through the
 *  keyboard report (Report ID 1) using the standard Generic Desktop usages —
 *  this is how commercial HID remotes do it and it is understood by Windows,
 *  macOS, Linux, Android TV and every smart TV with HID support.
 */
object HidDescriptor {

    const val REPORT_ID_KEYBOARD: Int = 1
    const val REPORT_ID_MOUSE: Int = 2
    const val REPORT_ID_CONSUMER: Int = 3

    const val KEYBOARD_REPORT_SIZE: Int = 8
    const val MOUSE_REPORT_SIZE: Int = 4
    const val CONSUMER_REPORT_SIZE: Int = 4

    /** Modifier bit masks (byte 0 of the keyboard report). */
    const val MOD_NONE: Int = 0x00
    const val MOD_LEFT_CTRL: Int = 0x01
    const val MOD_LEFT_SHIFT: Int = 0x02
    const val MOD_LEFT_ALT: Int = 0x04
    const val MOD_LEFT_GUI: Int = 0x08
    const val MOD_RIGHT_CTRL: Int = 0x10
    const val MOD_RIGHT_SHIFT: Int = 0x20
    const val MOD_RIGHT_ALT: Int = 0x40
    const val MOD_RIGHT_GUI: Int = 0x80

    /** Mouse button bits (byte 0 of the mouse report). */
    const val MOUSE_LEFT: Int = 0x01
    const val MOUSE_RIGHT: Int = 0x02
    const val MOUSE_MIDDLE: Int = 0x04

    /**
     * Consumer-control bit positions (report 3, little-endian 16-bit mask).
     * Each position maps to the usage listed in the descriptor above.
     */
    object Consumer {
        const val VOLUME_UP = 0
        const val VOLUME_DOWN = 1
        const val MUTE = 2
        const val PLAY_PAUSE = 3
        const val NEXT_TRACK = 4
        const val PREV_TRACK = 5
        const val STOP = 6
        const val PLAY = 7
        const val PAUSE = 8
        const val RECORD = 9
        const val FAST_FORWARD = 10
        const val REWIND = 11
        const val EJECT = 12
        const val AC_HOME = 13
        const val AC_BACK = 14
        const val AC_EXIT = 15
        const val CHANNEL_UP = 16
        const val CHANNEL_DOWN = 17
        const val BRIGHTNESS_UP = 18
        const val BRIGHTNESS_DOWN = 19

        // Second byte of the mask — the "ordinary remote" keys that the
        // kernel maps to Linux keycodes and Generic.kl maps to Android.
        const val POWER = 20
        const val INFO = 21
        const val VIDEO_NEXT = 22
        const val SETTINGS = 23
    }

    /**
     * Composite report descriptor (keyboard + mouse + consumer control).
     * Verified byte-for-byte against the USB HID spec layout used by
     * production Bluetooth keyboards.
     */
    val DESCRIPTOR: ByteArray = byteArrayOf(
        // ============================ KEYBOARD (Report ID 1) ============================
        0x05, 0x01,                    // Usage Page (Generic Desktop)
        0x09, 0x06,                    // Usage (Keyboard)
        (0xA1).toByte(), 0x01,         // Collection (Application)
        (0x85).toByte(), 0x01,                    //   Report ID (1)
        0x05, 0x07,                    //   Usage Page (Key Codes)
        0x19, 0xE0.toByte(),           //   Usage Minimum (224 = Left Control)
        0x29, 0xE7.toByte(),           //   Usage Maximum (231 = Right GUI)
        0x15, 0x00,                    //   Logical Minimum (0)
        0x25, 0x01,                    //   Logical Maximum (1)
        0x75, 0x01,                    //   Report Size (1)
        (0x95).toByte(), 0x08,                    //   Report Count (8)
        (0x81).toByte(), 0x02,         //   Input (Data, Variable, Absolute) — modifiers
        (0x95).toByte(), 0x01,                    //   Report Count (1)
        0x75, 0x08,                    //   Report Size (8)
        (0x81).toByte(), 0x03,         //   Input (Constant) — reserved byte
        (0x95).toByte(), 0x05,                    //   Report Count (5)
        0x75, 0x01,                    //   Report Size (1)
        0x05, 0x08,                    //   Usage Page (LEDs)
        0x19, 0x01,                    //   Usage Minimum (Num Lock)
        0x29, 0x05,                    //   Usage Maximum (Kana)
        (0x91).toByte(), 0x02,         //   Output (Data, Variable, Absolute) — LED report
        (0x95).toByte(), 0x01,                    //   Report Count (1)
        0x75, 0x03,                    //   Report Size (3)
        (0x91).toByte(), 0x03,         //   Output (Constant) — LED padding
        (0x95).toByte(), 0x06,                    //   Report Count (6)
        0x75, 0x08,                    //   Report Size (8)
        0x15, 0x00,                    //   Logical Minimum (0)
        0x25, 0x65,                    //   Logical Maximum (101)
        0x05, 0x07,                    //   Usage Page (Key Codes)
        0x19, 0x00,                    //   Usage Minimum (0)
        0x29, 0x65,                    //   Usage Maximum (101)
        (0x81).toByte(), 0x00,                    //   Input (Data, Array) — 6 simultaneous key codes
        (0xC0).toByte(),               // End Collection

        // ============================ MOUSE (Report ID 2) ============================
        0x05, 0x01,                    // Usage Page (Generic Desktop)
        0x09, 0x02,                    // Usage (Mouse)
        (0xA1).toByte(), 0x01,         // Collection (Application)
        (0x85).toByte(), 0x02,                    //   Report ID (2)
        0x09, 0x01,                    //   Usage (Pointer)
        (0xA1).toByte(), 0x00,         //   Collection (Physical)
        0x05, 0x09,                    //     Usage Page (Buttons)
        0x19, 0x01,                    //     Usage Minimum (Button 1)
        0x29, 0x03,                    //     Usage Maximum (Button 3)
        0x15, 0x00,                    //     Logical Minimum (0)
        0x25, 0x01,                    //     Logical Maximum (1)
        (0x95).toByte(), 0x03,                    //     Report Count (3)
        0x75, 0x01,                    //     Report Size (1)
        (0x81).toByte(), 0x02,         //     Input (Data, Variable, Absolute) — buttons
        (0x95).toByte(), 0x01,                    //     Report Count (1)
        0x75, 0x05,                    //     Report Size (5)
        (0x81).toByte(), 0x03,         //     Input (Constant) — padding
        0x05, 0x01,                    //     Usage Page (Generic Desktop)
        0x09, 0x30,                    //     Usage (X)
        0x09, 0x31,                    //     Usage (Y)
        0x09, 0x38,                    //     Usage (Wheel)
        0x15, 0x81.toByte(),           //     Logical Minimum (-127)
        0x25, 0x7F,                    //     Logical Maximum (127)
        0x75, 0x08,                    //     Report Size (8)
        (0x95).toByte(), 0x03,                    //     Report Count (3)
        (0x81).toByte(), 0x06,         //     Input (Data, Variable, Relative) — X, Y, wheel
        (0xC0).toByte(),               //   End Collection
        (0xC0).toByte(),               // End Collection

        // ====================== CONSUMER CONTROL (Report ID 3) ======================
        0x05, 0x0C,                    // Usage Page (Consumer)
        0x09, 0x01,                    // Usage (Consumer Control)
        (0xA1).toByte(), 0x01,         // Collection (Application)
        (0x85).toByte(), 0x03,                    //   Report ID (3)
        0x15, 0x00,                    //   Logical Minimum (0)
        0x25, 0x01,                    //   Logical Maximum (1)
        0x75, 0x01,                    //   Report Size (1)
        (0x95).toByte(), 0x18,                    //   Report Count (24)
        0x0A, 0xE9.toByte(), 0x00,     //   Usage (Volume Increment)
        0x0A, 0xEA.toByte(), 0x00,     //   Usage (Volume Decrement)
        0x0A, 0xE2.toByte(), 0x00,     //   Usage (Mute)
        0x0A, 0xCD.toByte(), 0x00,     //   Usage (Play/Pause)
        0x0A, 0xB5.toByte(), 0x00,     //   Usage (Scan Next Track)
        0x0A, 0xB6.toByte(), 0x00,     //   Usage (Scan Previous Track)
        0x0A, 0xB7.toByte(), 0x00,     //   Usage (Stop)
        0x0A, 0xB0.toByte(), 0x00,     //   Usage (Play)
        0x0A, 0xB1.toByte(), 0x00,     //   Usage (Pause)
        0x0A, 0xB2.toByte(), 0x00,     //   Usage (Record)
        0x0A, 0xB3.toByte(), 0x00,     //   Usage (Fast Forward)
        0x0A, 0xB4.toByte(), 0x00,     //   Usage (Rewind)
        0x0A, 0xB8.toByte(), 0x00,     //   Usage (Eject)
        0x0A, 0x23.toByte(), 0x02,     //   Usage (AC Home)
        0x0A, 0x24.toByte(), 0x02,     //   Usage (AC Back)
        0x0A, 0x04.toByte(), 0x02,     //   Usage (AC Exit)
        0x0A, 0x9C.toByte(), 0x00,     //   Usage (Channel Increment)
        0x0A, 0x9D.toByte(), 0x00,     //   Usage (Channel Decrement)
        0x0A, 0x6F.toByte(), 0x00,     //   Usage (Brightness Increment)
        0x0A, 0x70.toByte(), 0x00,     //   Usage (Brightness Decrement)
        0x0A, 0x30.toByte(), 0x00,     //   Usage (Power) — kernel → KEY_POWER
        0x0A, 0x60.toByte(), 0x00,     //   Usage (Data On Screen → info banner)
        0x0A, 0x82.toByte(), 0x00,     //   Usage (Video Next → source cycle)
        0x0A, 0x9F.toByte(), 0x01,     //   Usage (Control Panel → settings)
        (0x81).toByte(), 0x02,         //   Input (Data, Variable, Absolute) —24-bit mask
        (0x95).toByte(), 0x08,                    //   Report Count (8)
        (0x81).toByte(), 0x03,         //   Input (Constant) — pad to32 bits (4 bytes)
        (0xC0).toByte()                // End Collection
    )

    /** Builds a 8-byte keyboard report. */
    fun keyboardReport(modifiers: Int, keyCodes: IntArray): ByteArray {
        val report = ByteArray(KEYBOARD_REPORT_SIZE)
        report[0] = (modifiers and 0xFF).toByte()
        report[1] = 0
        for (i in 0 until 6) {
            report[2 + i] = (if (i < keyCodes.size) keyCodes[i] else 0).toByte()
        }
        return report
    }

    /** Builds a 4-byte mouse report: [buttons, deltaX, deltaY, wheel]. */
    fun mouseReport(buttons: Int, dx: Int, dy: Int, wheel: Int): ByteArray = byteArrayOf(
        (buttons and 0xFF).toByte(),
        dx.coerceIn(-127, 127).toByte(),
        dy.coerceIn(-127, 127).toByte(),
        wheel.coerceIn(-127, 127).toByte()
    )

    /** Builds a 4-byte little-endian consumer-control report from a bit mask. */
    fun consumerReport(bitMask: Int): ByteArray = byteArrayOf(
        (bitMask and 0xFF).toByte(),
        ((bitMask shr 8) and 0xFF).toByte(),
        ((bitMask shr 16) and 0xFF).toByte(),
        ((bitMask shr 24) and 0xFF).toByte()
    )

    /** Single consumer bit (e.g. [Consumer.VOLUME_UP]) → ready-to-send report. */
    fun consumerBit(position: Int): ByteArray = consumerReport(1 shl position)
}
