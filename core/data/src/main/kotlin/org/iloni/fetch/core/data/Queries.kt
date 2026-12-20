package org.iloni.fetch.core.data

/**
 * A `LIKE … ESCAPE '\'` pattern matching [query] anywhere, with SQL wildcards in it taken
 * literally. SQLite's LIKE is case-insensitive for ASCII.
 */
internal fun likePattern(query: String): String {
    val escaped =
        buildString {
            for (char in query.trim()) {
                if (char == '\\' || char == '%' || char == '_') append('\\')
                append(char)
            }
        }
    return "%$escaped%"
}
