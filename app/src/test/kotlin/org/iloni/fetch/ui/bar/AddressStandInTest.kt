package org.iloni.fetch.ui.bar

import androidx.compose.ui.unit.dp
import org.iloni.fetch.core.data.settings.BarAction
import org.iloni.fetch.core.data.settings.BarButtons
import org.iloni.fetch.core.data.settings.BarForm
import org.iloni.fetch.core.design.FetchSpacing
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AddressStandInTest {
    private val media = AddressStandIn.Media(MediaChrome("Song"), MediaActions())

    @Test
    fun editingAndFindingKeepTheBar() {
        assertNull(addressStandIn(BarMode.Editing, media = media))
        assertNull(addressStandIn(BarMode.FindInPage, media = media))
        assertEquals(media, addressStandIn(BarMode.Browsing, media = media))
        assertEquals(media, addressStandIn(BarMode.Collapsed, media = media))
        assertNull(addressStandIn(BarMode.Browsing))
    }

    @Test
    fun withNothingGoingOnNoButtonStepsAside() {
        for (form in BarForm.entries) {
            for (width in listOf(240.dp, 288.dp, 380.dp, 900.dp)) {
                val room = form.roomFor(width, form.defaultButtons, activities = 0, standIn = false)
                assertEquals(BarRoom(activities = 0, yielding = emptySet()), room)
            }
        }
    }

    @Test
    fun anActivityTakesSpareRoomFirst() {
        val room = BarForm.Pill.roomFor(380.dp, BarForm.Pill.defaultButtons, activities = 1, standIn = false)

        assertEquals(BarRoom(activities = 1, yielding = emptySet()), room)
    }

    @Test
    fun onAFullBarTheLastOfTheUsersButtonsStepsAside() {
        val full =
            BarButtons(
                before = listOf(BarAction.Reload),
                after = listOf(BarAction.Share, BarAction.Tabs, BarAction.Menu),
            )

        val room = BarForm.Pill.roomFor(350.dp, full, activities = 1, standIn = false)

        assertEquals(BarRoom(activities = 1, yielding = setOf(BarAction.Share)), room)
    }

    @Test
    fun theTabCountAndTheMenuStayForAnActivity() {
        val room = BarForm.Pill.roomFor(288.dp, BarForm.Pill.defaultButtons, activities = 1, standIn = false)

        assertEquals(BarRoom(activities = 1, yielding = emptySet()), room)
    }

    @Test
    fun aStandInTakesTheUsersButtonsOnlyWhereItHasTo() {
        val own = BarButtons(before = listOf(BarAction.Reload), after = listOf(BarAction.Tabs, BarAction.Menu))

        assertEquals(emptySet<BarAction>(), BarForm.TwoRows.roomFor(800.dp, own, 0, standIn = true).yielding)
        assertEquals(setOf(BarAction.Reload), BarForm.Pill.roomFor(350.dp, own, 0, standIn = true).yielding)
        assertEquals(
            setOf(BarAction.Reload),
            BarForm.TwoRows.roomFor(560.dp, own, 0, standIn = true, alone = true).yielding,
        )
        // The narrowest windows: the menu, which has the tabs too, is what always stays.
        assertEquals(
            setOf(BarAction.Reload, BarAction.Tabs),
            BarForm.Pill.roomFor(280.dp, own, 0, standIn = true).yielding,
        )
    }

    @Test
    fun theUrlPillGrowsForWhatGoesOnUpToHalfTheRow() {
        val spacing = FetchSpacing()

        fun width(
            row: Int,
            activities: Int = 0,
            standIn: Boolean = false,
        ) = spacing.urlPillWidth(240.dp, row.dp, activities, standIn, controls = 1)

        assertEquals(240.dp, width(row = 850))
        assertEquals(288.dp, width(row = 850, activities = 1))
        assertEquals(328.dp, width(row = 850, standIn = true))
        assertEquals(284.dp, width(row = 568, standIn = true))
        assertTrue("never narrower than at rest", width(row = 400, standIn = true) == 240.dp)
    }

    @Test
    fun aDownloadsNoticeComesBeforeTheMediaControlsButNotBeforeTyping() {
        assertEquals(notice, addressStandIn(BarMode.Browsing, download = notice, media = media))
        assertEquals(notice, addressStandIn(BarMode.Collapsed, download = notice))
        assertNull(addressStandIn(BarMode.Editing, download = notice, media = media))
        assertNull(addressStandIn(BarMode.FindInPage, download = notice))
    }

    @Test
    fun withRoomForOneTheMediaIsShown() {
        val both = BarActivities(media = MediaChrome("Song"), downloads = DownloadProgress())

        assertEquals(both, both.fitting(2))
        assertEquals(BarActivities(media = both.media), both.fitting(1).copy(downloads = null))
        assertNull(both.fitting(1).downloads)
        assertEquals(0, both.fitting(0).count)
        val downloads = BarActivities(downloads = both.downloads)
        assertEquals(downloads, downloads.fitting(1))
    }

    @Test
    fun theUsersDownloadsButtonIsTheLastToStepAsideWhileItHasTheRing() {
        val own = BarButtons(before = listOf(BarAction.Reload), after = listOf(BarAction.Downloads, BarAction.Menu))

        fun yielding(last: BarAction?) =
            BarForm.Pill.roomFor(300.dp, own, activities = 1, standIn = false, last = last).yielding

        assertEquals(setOf(BarAction.Downloads), yielding(last = null))
        assertEquals(setOf(BarAction.Reload), yielding(last = BarAction.Downloads))
    }

    @Test
    fun progressIsToldInQuarters() {
        val progress = DownloadProgress()
        assertNull(progress.percent)
        for ((fraction, percent) in listOf(0f to 0, 0.24f to 0, 0.25f to 25, 0.74f to 50, 1f to 100)) {
            progress.fraction = fraction
            assertEquals(percent, progress.percent)
        }
    }

    private val notice =
        AddressStandIn.Download(1, AddressStandIn.Download.Stage.Started, "a.pdf", "", "", false, {}, {})

    @Test
    fun selectedTextComesBeforeWhatGoesOnByItself() {
        val selection = AddressStandIn.Selection(SelectionActions())

        for (mode in listOf(BarMode.Browsing, BarMode.Collapsed)) {
            assertEquals(selection, addressStandIn(mode, selection, notice, media))
        }
        for (mode in listOf(BarMode.Editing, BarMode.FindInPage)) {
            assertNull(addressStandIn(mode, selection, notice, media))
        }
    }
}
