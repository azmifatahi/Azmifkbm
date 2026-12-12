package com.hidbridge.app.wifi

/**
 * Minimal, dependency-free Protocol Buffers wire codec.
 *
 * Supports exactly the two wire types the Android TV Remote v2 protocol uses
 * (varint = 0, length-delimited = 2) — enough to speak both `polo.proto`
 * (pairing, proto2) and `remotemessage.proto` (control, proto3) without
 * pulling in a codegen plugin.
 *
 * Framing on the socket is handled separately: every message is prefixed with
 * a varint length (see [readFramed] / [writeFramed]).
 */

// ---------------------------------------------------------------------------
// Writer
// ---------------------------------------------------------------------------

class ProtoWriter {
    private val out = java.io.ByteArrayOutputStream(64)

    /** Writes a field key: (fieldNumber << 3) | wireType. */
    private fun key(field: Int, wireType: Int) {
        writeVarint(((field shl 3) or wireType).toLong())
    }

    private fun writeVarint(value: Long) {
        var v = value
        while (true) {
            // Canonical varint: emit the final byte once it fits in 7 bits.
            if (v in 0L..127L) {
                out.write(v.toInt())
                return
            }
            out.write(((v and 0x7F) or 0x80L).toInt())
            v = v ushr 7
        }
    }

    /** proto2/proto3 varint field (int32/uint32/int64/enum/bool). */
    fun varint(field: Int, value: Long): ProtoWriter {
        key(field, 0)
        writeVarint(value)
        return this
    }

    fun varint(field: Int, value: Int): ProtoWriter = varint(field, value.toLong())

    fun boolean(field: Int, value: Boolean): ProtoWriter = varint(field, if (value) 1L else 0L)

    /** Length-delimited field (bytes / string / embedded message). */
    fun bytes(field: Int, data: ByteArray): ProtoWriter {
        key(field, 2)
        writeVarint(data.size.toLong())
        out.write(data)
        return this
    }

    fun string(field: Int, value: String): ProtoWriter = bytes(field, value.toByteArray(Charsets.UTF_8))

    /** Embedded message built by [block]. */
    fun message(field: Int, block: ProtoWriter.() -> Unit): ProtoWriter =
        bytes(field, ProtoWriter().apply(block).toByteArray())

    fun toByteArray(): ByteArray = out.toByteArray()
}

// ---------------------------------------------------------------------------
// Reader
// ---------------------------------------------------------------------------

/** One decoded wire-level field. */
sealed class ProtoField {
    abstract val field: Int

    data class Varint(override val field: Int, val value: Long) : ProtoField()
    data class Len(override val field: Int, val data: ByteArray) : ProtoField() {
        override fun equals(other: Any?): Boolean =
            other is Len && other.field == field && other.data.contentEquals(data)

        override fun hashCode(): Int = field * 31 + data.contentHashCode()
    }
    /** Fixed64 / fixed32 — not produced by the TV protocol; kept for completeness. */
    data class Fixed(override val field: Int, val bytes: ByteArray) : ProtoField() {
        override fun equals(other: Any?): Boolean =
            other is Fixed && other.field == field && other.bytes.contentEquals(bytes)

        override fun hashCode(): Int = field * 31 + bytes.contentHashCode()
    }
}

class ProtoParseException(message: String) : Exception(message)

/** Decodes a complete message body into wire-level fields. */
fun parseProto(data: ByteArray): List<ProtoField> {
    val fields = mutableListOf<ProtoField>()
    var pos = 0

    fun readVarint(): Long {
        var result = 0L
        var shift = 0
        while (true) {
            if (pos >= data.size) throw ProtoParseException("truncated varint")
            val b = data[pos].toInt() and 0xFF
            pos++
            result = result or ((b and 0x7F).toLong() shl shift)
            if (b and 0x80 == 0) return result
            shift += 7
            if (shift > 63) throw ProtoParseException("varint too long")
        }
    }

    while (pos < data.size) {
        val key = readVarint()
        val field = (key ushr 3).toInt()
        val wireType = (key and 0x7).toInt()
        when (wireType) {
            0 -> fields += ProtoField.Varint(field, readVarint())
            2 -> {
                val len = readVarint().toInt()
                if (len < 0 || pos + len > data.size) throw ProtoParseException("bad length")
                fields += ProtoField.Len(field, data.copyOfRange(pos, pos + len))
                pos += len
            }
            1 -> {
                if (pos + 8 > data.size) throw ProtoParseException("truncated fixed64")
                fields += ProtoField.Fixed(field, data.copyOfRange(pos, pos + 8))
                pos += 8
            }
            5 -> {
                if (pos + 4 > data.size) throw ProtoParseException("truncated fixed32")
                fields += ProtoField.Fixed(field, data.copyOfRange(pos, pos + 4))
                pos += 4
            }
            else -> throw ProtoParseException("unsupported wire type $wireType")
        }
    }
    return fields
}

// ---------------------------------------------------------------------------
// Socket framing: varint(length) || message
// ---------------------------------------------------------------------------

/** Reads one length-prefixed message from [input]. Returns null on EOF. */
fun readFramed(input: java.io.InputStream): ByteArray? {
    var length = 0L
    var shift = 0
    while (true) {
        val b = input.read()
        if (b == -1) {
            return if (shift == 0) null else throw ProtoParseException("truncated frame length")
        }
        length = length or ((b and 0x7F).toLong() shl shift)
        if (b and 0x80 == 0) break
        shift += 7
        if (shift > 63) throw ProtoParseException("frame length too long")
    }
    if (length < 0 || length > 1 shl 20) throw ProtoParseException("frame too large: $length")
    val buf = ByteArray(length.toInt())
    var read = 0
    while (read < buf.size) {
        val n = input.read(buf, read, buf.size - read)
        if (n == -1) throw ProtoParseException("truncated frame body")
        read += n
    }
    return buf
}

/** Writes one length-prefixed message to [output] and flushes. */
fun writeFramed(output: java.io.OutputStream, message: ByteArray) {
    var len = message.size
    while (true) {
        val b = len and 0x7F
        len = len ushr 7
        if (len == 0) {
            output.write(b)
            break
        }
        output.write(b or 0x80)
    }
    output.write(message)
    output.flush()
}
