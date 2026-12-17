package org.vaxcer.web.routing

internal object PathDecoder {
    fun decode(segment: String): String = decodePathSegment(segment, ::InvalidPathException)
}

/** A malformed request path. The transport returns 400. */
public class InvalidPathException(message: String) : IllegalArgumentException(message)
