package org.iloni.fetch.core.data.settings

/**
 * A search engine the address bar can send queries to. [searchTemplate] has `%s` where the
 * URL-encoded query goes, as `AddressResolver` expects.
 */
data class SearchEngine(
    /** The stable key stored in settings; never rename one that has shipped. */
    val id: String,
    val name: String,
    val searchTemplate: String,
)

/** The built-in catalog. Fetch offers no custom engines in v1. */
object SearchEngines {
    val Google = SearchEngine("google", "Google", "https://www.google.com/search?q=%s")
    val DuckDuckGo = SearchEngine("duckduckgo", "DuckDuckGo", "https://duckduckgo.com/?q=%s")
    val Startpage = SearchEngine("startpage", "Startpage", "https://www.startpage.com/sp/search?query=%s")
    val Kagi = SearchEngine("kagi", "Kagi", "https://kagi.com/search?q=%s")
    val Brave = SearchEngine("brave", "Brave Search", "https://search.brave.com/search?q=%s")
    val Ecosia = SearchEngine("ecosia", "Ecosia", "https://www.ecosia.org/search?q=%s")

    /** In the order Settings lists them. */
    val all: List<SearchEngine> = listOf(Google, DuckDuckGo, Startpage, Kagi, Brave, Ecosia)

    val Default: SearchEngine = Google

    /** The engine stored as [id], or [Default] for an unknown or missing id. */
    fun byId(id: String?): SearchEngine = all.firstOrNull { it.id == id } ?: Default
}
