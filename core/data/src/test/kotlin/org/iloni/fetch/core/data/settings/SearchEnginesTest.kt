package org.iloni.fetch.core.data.settings

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SearchEnginesTest {
    @Test
    fun everyEngineHasAUniqueIdAndAnHttpsQueryTemplate() {
        assertEquals(
            SearchEngines.all.size,
            SearchEngines.all
                .map { it.id }
                .toSet()
                .size,
        )
        SearchEngines.all.forEach { engine ->
            assertTrue(engine.id, engine.searchTemplate.startsWith("https://"))
            assertEquals(engine.id, 1, Regex("%s").findAll(engine.searchTemplate).count())
        }
    }

    @Test
    fun theCatalogIsTheV1Six() {
        assertEquals(
            listOf("Google", "DuckDuckGo", "Startpage", "Kagi", "Brave Search", "Ecosia"),
            SearchEngines.all.map { it.name },
        )
        assertTrue(SearchEngines.Default in SearchEngines.all)
    }

    @Test
    fun unknownIdsResolveToTheDefault() {
        assertEquals(SearchEngines.DuckDuckGo, SearchEngines.byId("duckduckgo"))
        assertEquals(SearchEngines.Default, SearchEngines.byId("altavista"))
        assertEquals(SearchEngines.Default, SearchEngines.byId(null))
    }
}
