package org.vaxcer.data

import org.vaxcer.core.pagination.PageRequest

/** One page of results, with no count query. */
public data class Slice<out T>(
    val content: List<T>,
    val page: Long,
    val size: Int,
    val hasNext: Boolean,
)

/** Results and totals for the same filter. An empty result has zero pages. */
public data class Page<out T>(
    val content: List<T>,
    val page: Long,
    val size: Int,
    val totalElements: Long,
) {
    init {
        require(size > 0 && page >= 0 && totalElements >= 0) { "Invalid page size, page number or total count" }
    }

    public val totalPages: Long get() = if (totalElements == 0L) 0 else (totalElements - 1) / size + 1
    public val hasNext: Boolean get() = page < totalPages - 1
}

internal fun <T> List<T>.toSlice(request: PageRequest): Slice<T> {
    val hasNext = size > request.size
    return Slice(if (hasNext) take(request.size) else this, request.page, request.size, hasNext)
}
