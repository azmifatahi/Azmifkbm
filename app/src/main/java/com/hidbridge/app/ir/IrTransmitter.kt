package com.hidbridge.app.ir

import android.content.Context
import android.hardware.ConsumerIrManager
import android.util.Log

/**
 * Thin wrapper around [ConsumerIrManager]. Works fully offline — no network,
 * no Bluetooth: the phone's IR blaster is the only requirement.
 *
 * Notes from AOSP ConsumerIrService: every pattern slice must be positive,
 * the whole pattern must stay under2 seconds, and transmit() requires the
 * install-time `android.permission.TRANSMIT_IR`.
 */
class IrTransmitter(context: Context) {

    companion object {
        private const val TAG = "IrTransmitter"
    }

    private val manager: ConsumerIrManager? = try {
        context.applicationContext
            .getSystemService(Context.CONSUMER_IR_SERVICE) as? ConsumerIrManager
    } catch (e: Exception) {
        Log.w(TAG, "ConsumerIrManager unavailable", e)
        null
    }

    /** True when the device actually has an IR blaster. */
    val isAvailable: Boolean
        get() = try {
            manager?.hasIrEmitter() == true
        } catch (e: Exception) {
            false
        }

    /** Human-readable carrier ranges, for the diagnostics line. */
    val carrierInfo: String
        get() = try {
            val ranges = manager?.carrierFrequencies
            if (ranges == null || ranges.isEmpty()) {
                "نطاق التردد غير معروف"
            } else {
                ranges.joinToString("، ") {
                    "${it.minFrequency / 1000}–${it.maxFrequency / 1000} كيلوهرتز"
                }
            }
        } catch (e: Exception) {
            "تعذّر قراءة الترددات"
        }

    /**
     * Transmits one encoded signal. Returns a user-facing Arabic message on
     * success or a descriptive failure (no hardware / out of range / invalid).
     */
    fun transmit(encoded: EncodedIr): Result<String> {
        val mgr = manager ?: return Result.failure(IllegalStateException("لا يوجد جهاز إرسال"))
        if (!isAvailable) return Result.failure(IllegalStateException("الهاتف بدون مستشعر IR"))
        if (!IrEncoder.isValid(encoded)) {
            return Result.failure(IllegalArgumentException("نمط إشارة غير صالح"))
        }
        // Clamp the carrier into a range the device reports, when it reports any.
        var frequency = encoded.frequency
        try {
            val ranges = mgr.carrierFrequencies
            if (ranges != null && ranges.isNotEmpty() &&
                ranges.none { frequency in it.minFrequency..it.maxFrequency }
            ) {
                frequency = encoded.frequency.coerceIn(
                    ranges.minOf { it.minFrequency },
                    ranges.maxOf { it.maxFrequency },
                )
            }
        } catch (e: Exception) {
            // Older ROMs: transmit with the nominal frequency.
        }
        return try {
            mgr.transmit(frequency, encoded.pattern)
            Result.success("تم الإرسال عبر الأشعة (${frequency / 1000} كيلوهرتز)")
        } catch (e: SecurityException) {
            Result.failure(e)
        } catch (e: Exception) {
            Log.e(TAG, "transmit failed", e)
            Result.failure(e)
        }
    }
}
