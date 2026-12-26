package org.iloni.fetch.ui.devconsole

import org.iloni.fetch.core.engine.CapturedText
import org.iloni.fetch.core.engine.NetworkEntry
import org.iloni.fetch.core.engine.NetworkStatus
import org.iloni.fetch.core.engine.ResourceType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class NetworkLogTest {
    private val log = NetworkLog {}

    private fun say(vararg entries: NetworkEntry) {
        log.requested(entries.toList())
        log.publish()
    }

    private fun goTo(
        documentId: String?,
        isPreserved: Boolean = false,
    ) {
        log.navigated("https://example.com/next", documentId, isPreserved)
        log.publish()
    }

    private val ids get() = log.items.map { it.id }

    @Test
    fun aRequestKeepsItsPlaceAsMoreIsToldOfIt() {
        say(request("b", startedAt = 2), request("a", startedAt = 1))
        say(request("c", startedAt = 3), request("a", startedAt = 1, code = 200))
        assertEquals(listOf("a", "b", "c"), ids)
        assertEquals(200, (log.items.first() as NetworkItem.Request).entry.statusCode)
    }

    @Test
    fun onlyTheNewestAreKeptAndTheOthersDoNotComeBack() {
        repeat(NetworkLog.MAX_ITEMS + 1) { say(request("$it", startedAt = it.toLong())) }
        assertEquals(NetworkLog.MAX_ITEMS, ids.size)
        say(request("0", code = 200))
        assertEquals("1", ids.first())
        assertEquals("${NetworkLog.MAX_ITEMS}", ids.last())
    }

    @Test
    fun whatIsClearedDoesNotComeBack() {
        say(request("a"))
        log.clear()
        say(request("a", code = 200), request("b"))
        assertEquals(listOf("b"), ids)
    }

    @Test
    fun aNewPageStartsWithItsOwnRequests() {
        say(
            request("old", startedAt = 1),
            request("late", startedAt = 11),
            request("moved", "https://example.com/", ResourceType.Document, 10)
                .copy(status = NetworkStatus.Redirected("https://example.com/next")),
            request("page", "https://example.com/next", ResourceType.Document, 20).copy(waitedMs = 30),
            request("goodbye", type = ResourceType.Ping, startedAt = 55),
            request("style", type = ResourceType.Stylesheet, startedAt = 51),
        )
        goTo("page")
        assertEquals(listOf("moved", "page", "style"), ids)
    }

    @Test
    fun goingBackLeavesNothing() {
        say(request("a"))
        goTo(null)
        assertEquals(emptyList<String>(), ids)
    }

    @Test
    fun aPreservedLogHasANoteBetweenThePages() {
        say(request("old", startedAt = 1), request("page", type = ResourceType.Document, startedAt = 2))
        goTo("page", isPreserved = true)
        assertEquals("old", ids.first())
        assertEquals("https://example.com/next", (log.items[1] as NetworkItem.Navigated).url)
        assertEquals("page", ids.last())
    }

    @Test
    fun filtersAndSearchGoTogether() {
        say(
            request("doc", "https://a.example/", ResourceType.Document, code = 200),
            request("api", "https://a.example/api", code = 404),
            request("image", "https://b.example/api.png", ResourceType.Image, code = 200),
            request("tracker", type = ResourceType.Script).copy(status = NetworkStatus.BlockedAsTracker),
            request("stopped").copy(status = NetworkStatus.Cancelled),
        )
        assertEquals(2, log.errors)

        fun shown(filter: NetworkFilter): List<String> {
            log.filter = filter
            return log.shown().map { it.id }
        }
        assertEquals(listOf("api", "tracker"), shown(NetworkFilter.Errors))
        assertEquals(listOf("api", "stopped"), shown(NetworkFilter.Fetch))
        assertEquals(listOf("doc"), shown(NetworkFilter.Documents))
        assertEquals(listOf("tracker"), shown(NetworkFilter.Code))
        assertEquals(listOf("image"), shown(NetworkFilter.Media))
        log.query = " API "
        assertEquals(listOf("api", "image"), shown(NetworkFilter.All))
        assertEquals(listOf("image"), shown(NetworkFilter.Media))
    }

    @Test
    fun anOpenRequestStaysOnceThePageIsGone() {
        say(request("a"))
        log.open(log.items.single() as NetworkItem.Request)
        say(request("a", code = 200))
        assertEquals(200, log.opened?.entry?.statusCode)
        goTo(null)
        assertEquals("a", log.opened?.id)
        log.clear()
        assertNull(log.opened)
    }

    @Test
    fun anAnswerForAnotherRequestIsNotShown() {
        say(request("a"), request("b"))
        log.open(log.items.first() as NetworkItem.Request)
        log.answered("b", CapturedText("b's"))
        assertNull(log.body)
        log.answered("a", null)
        assertEquals(ResponseBody.Gone, log.body)
    }

    @Test
    fun whatWasUnderWayIsLostWithTheProcess() {
        say(request("a"), request("b", code = 200).copy(status = NetworkStatus.Done))
        log.loseTrack()
        log.publish()
        assertEquals(listOf(true, false), log.items.map { (it as NetworkItem.Request).isLost })
    }
}

internal fun request(
    id: String,
    url: String = "https://example.com/$id",
    type: ResourceType = ResourceType.Fetch,
    startedAt: Long = 1,
    code: Int? = null,
) = NetworkEntry(
    id = id,
    url = url,
    method = "GET",
    type = type,
    startedAt = startedAt,
    status = if (code == null) NetworkStatus.Pending else NetworkStatus.Done,
    statusCode = code,
)
