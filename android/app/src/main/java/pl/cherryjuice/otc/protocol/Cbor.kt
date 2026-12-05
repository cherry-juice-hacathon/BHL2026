package pl.cherryjuice.otc.protocol

import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.CharBuffer
import java.nio.charset.CodingErrorAction

/** Immutable byte string: content equality, defensive copies, suitable as a map key. */
class Bytes private constructor(private val data: ByteArray) : Comparable<Bytes> {
    val size get() = data.size
    fun copy(): ByteArray = data.copyOf()
    override fun equals(other: Any?) = other is Bytes && data.contentEquals(other.data)
    override fun hashCode() = data.contentHashCode()
    override fun compareTo(other: Bytes): Int {
        for (i in 0 until minOf(size, other.size)) {
            val c = (data[i].toInt() and 255).compareTo(other.data[i].toInt() and 255)
            if (c != 0) return c
        }
        return size.compareTo(other.size)
    }
    companion object { fun of(data: ByteArray) = Bytes(data.copyOf()) }
}

sealed interface Cbor {
    data class UInt(val value: ULong) : Cbor
    data class Bstr(val value: Bytes) : Cbor
    data class Text(val value: String) : Cbor
    data class Arr(val values: List<Cbor>) : Cbor
    data class Dict(val values: Map<Cbor, Cbor>) : Cbor
}

fun uint(value: Int): Cbor.UInt { require(value >= 0); return Cbor.UInt(value.toULong()) }
fun bytes(value: ByteArray) = Cbor.Bstr(Bytes.of(value))
fun record(vararg fields: Cbor) = Cbor.Dict(fields.mapIndexed { i, value -> uint(i) to value }.toMap())

data class CborLimits(
    val maxBytes: Int = 256 * 1024,
    val maxDepth: Int = 24,
    val maxItems: Int = 32_768
) {
    init { require(maxBytes in 1..16 * 1024 * 1024 && maxDepth in 1..64 && maxItems in 1..262144) }
}

/**
 * RFC 8949 core deterministic subset, not a new wire format.
 * Supports only unsigned ints, byte/text strings, definite arrays and maps.
 * Map keys are unsigned integers (records) or bytes32 (proof dictionaries).
 * Full uint64 retained as ULong. No allocation based on an unbounded wire length.
 */
object CborCodec {
    fun encode(value: Cbor, limits: CborLimits = CborLimits()): ByteArray =
        Writer(limits).apply { item(value, 0) }.result()

    fun decode(encoded: ByteArray, limits: CborLimits = CborLimits()): Cbor {
        require(encoded.size in 1..limits.maxBytes)
        val reader = Reader(encoded, limits)
        val value = reader.item(0)
        require(reader.position == encoded.size) { "Trailing CBOR data" }
        require(encode(value, limits).contentEquals(encoded)) { "Noncanonical CBOR" }
        return value
    }

    private fun validKey(k: Cbor): Boolean =
        k is Cbor.UInt || (k is Cbor.Bstr && k.value.size == 32)

    private class Writer(private val limits: CborLimits) {
        private val out = ByteArrayOutputStream()
        private var items = 0
        fun result() = out.toByteArray()
        private fun octet(b: Int) { require(out.size() < limits.maxBytes); out.write(b) }
        private fun raw(b: ByteArray) {
            require(b.size <= limits.maxBytes - out.size())
            out.write(b)
        }
        private fun head(major: Int, n: ULong) {
            val prefix = major shl 5
            when {
                n < 24uL -> octet(prefix or n.toInt())
                n <= 0xffuL -> { octet(prefix or 24); octet(n.toInt()) }
                n <= 0xffffuL -> { octet(prefix or 25); number(n, 2) }
                n <= 0xffffffffuL -> { octet(prefix or 26); number(n, 4) }
                else -> { octet(prefix or 27); number(n, 8) }
            }
        }
        private fun number(n: ULong, width: Int) {
            for (shift in (width - 1) * 8 downTo 0 step 8) octet((n shr shift).toInt() and 255)
        }
        fun item(v: Cbor, depth: Int) {
            require(depth <= limits.maxDepth && ++items <= limits.maxItems)
            when (v) {
                is Cbor.UInt -> head(0, v.value)
                is Cbor.Bstr -> { head(2, v.value.size.toULong()); raw(v.value.copy()) }
                is Cbor.Text -> {
                    require(v.value.length <= limits.maxBytes)
                    val b = Charsets.UTF_8.newEncoder().onMalformedInput(CodingErrorAction.REPORT)
                        .onUnmappableCharacter(CodingErrorAction.REPORT).encode(CharBuffer.wrap(v.value))
                    val raw = ByteArray(b.remaining()).also { b.get(it) }
                    head(3, raw.size.toULong()); raw(raw)
                }
                is Cbor.Arr -> {
                    require(v.values.size <= limits.maxItems - items)
                    head(4, v.values.size.toULong())
                    v.values.forEach { item(it, depth + 1) }
                }
                is Cbor.Dict -> {
                    require(v.values.size <= (limits.maxItems - items) / 2)
                    require(v.values.keys.all(::validKey))
                    val keys = v.values.keys.map { it to Bytes.of(encode(it, limits)) }.sortedBy { it.second }
                    head(5, keys.size.toULong())
                    keys.forEach { (k, _) -> item(k, depth + 1); item(v.values.getValue(k), depth + 1) }
                }
            }
        }
    }

    private class Reader(private val input: ByteArray, private val limits: CborLimits) {
        var position = 0
            private set
        private var items = 0
        private fun octet(): Int { require(position < input.size) { "Truncated CBOR" }; return input[position++].toInt() and 255 }
        private fun argument(ai: Int): ULong {
            if (ai < 24) return ai.toULong()
            val width = when(ai) { 24 -> 1; 25 -> 2; 26 -> 4; 27 -> 8; else -> error("Indefinite or reserved CBOR") }
            var value = 0uL
            repeat(width) { value = (value shl 8) or octet().toULong() }
            val min = when(width) { 1 -> 24uL; 2 -> 256uL; 4 -> 65536uL; else -> 4294967296uL }
            require(value >= min) { "Nonminimal CBOR argument" }
            return value
        }
        private fun length(n: ULong, max: Int): Int {
            require(max >= 0 && n <= max.toULong()) { "CBOR length limit" }
            return n.toInt()
        }
        private fun raw(n: ULong): ByteArray {
            val count = length(n, input.size - position)
            return input.copyOfRange(position, position + count).also { position += count }
        }
        fun item(depth: Int): Cbor {
            require(depth <= limits.maxDepth && ++items <= limits.maxItems)
            val h = octet()
            val major = h ushr 5
            require(major in setOf(0, 2, 3, 4, 5)) { "Unsupported CBOR major type" }
            val n = argument(h and 31)
            return when(major) {
                0 -> Cbor.UInt(n)
                2 -> bytes(raw(n))
                3 -> Cbor.Text(Charsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(raw(n))).toString())
                4 -> {
                    val count = length(n, minOf(input.size-position, limits.maxItems-items))
                    Cbor.Arr(List(count) { item(depth + 1) })
                }
                else -> {
                    val count = length(n, minOf((input.size-position)/2, (limits.maxItems-items)/2))
                    val map = linkedMapOf<Cbor,Cbor>()
                    var last: Bytes? = null
                    repeat(count) {
                        val start = position
                        val k = item(depth + 1)
                        require(validKey(k))
                        val encoded = Bytes.of(input.copyOfRange(start, position))
                        require(last == null || last!! < encoded) { "Duplicate or unordered map key" }
                        last = encoded
                        require(map.put(k, item(depth + 1)) == null)
                    }
                    Cbor.Dict(map.toMap())
                }
            }
        }
    }
}
