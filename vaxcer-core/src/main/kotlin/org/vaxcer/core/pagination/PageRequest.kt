package org.vaxcer.core.pagination

/** Zero-based page number and number of items to return. A slice may read one additional item. */
public data class PageRequest(val page: Long = 0, val size: Int = 20) {
    init {
        require(page >= 0) { "Page number must be nonnegative" }
        require(size in 1 until Int.MAX_VALUE) { "Page size must be between 1 and ${Int.MAX_VALUE - 1}" }
        require(page <= Long.MAX_VALUE / size) { "Page offset exceeds the range of Long" }
    }

    public val offset: Long get() = page * size
}
