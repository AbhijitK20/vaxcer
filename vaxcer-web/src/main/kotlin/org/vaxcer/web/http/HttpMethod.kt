package org.vaxcer.web.http

public enum class HttpMethod {
    GET, HEAD, POST, PUT, PATCH, DELETE, OPTIONS, TRACE, CONNECT, QUERY;

    public companion object {
        private val byName = entries.associateBy { it.name }

        /** Returns null for an unsupported method. */
        public fun resolve(name: String): HttpMethod? = byName[name.uppercase()]
    }
}
