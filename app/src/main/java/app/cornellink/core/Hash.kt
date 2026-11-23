package app.cornellink.core

/** Small deterministic hash (FNV-1a, 64-bit) used for stable keys and the `ci_hash` field. */
object Hash {
    private const val OFFSET = -0x340d631b7bdddcdbL // 0xcbf29ce484222325
    private const val PRIME = 0x100000001b3L

    fun fnv(text: String): Long {
        var h = OFFSET
        for (b in text.toByteArray(Charsets.UTF_8)) {
            h = h xor (b.toLong() and 0xff)
            h *= PRIME
        }
        return h
    }

    /** 12 hex characters: plenty to tell two versions of a note apart. */
    fun short(text: String): String = java.lang.Long.toHexString(fnv(text)).padStart(16, '0').take(12)

    fun ofIds(ids: Collection<Long>): String = short(ids.sorted().joinToString(","))
}
