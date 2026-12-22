package org.iloni.fetch.core.data.sites

import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.iloni.fetch.core.data.TestClock
import org.iloni.fetch.core.data.testDatabase
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class RoomSiteOverrideRepositoryTest {
    private val database = testDatabase()
    private val clock = TestClock()
    private val repository = RoomSiteOverrideRepository(database.siteOverrides(), clock)

    @After
    fun closeDatabase() {
        database.close()
    }

    @Test
    fun aSiteFollowsTheTierUntilOverridden() =
        runTest {
            assertNull(repository.override(ORIGIN).first())

            repository.setDesktopMode(ORIGIN, true)

            assertEquals(
                SiteOverride(ORIGIN, desktopMode = true, updatedAtEpochMs = 1_000L),
                repository.override(ORIGIN).first(),
            )
        }

    @Test
    fun settingAgainReplacesTheOverride() =
        runTest {
            repository.setDesktopMode(ORIGIN, true)
            clock.now = 2_000L
            repository.setDesktopMode(ORIGIN, false)

            assertEquals(listOf(SiteOverride(ORIGIN, false, 2_000L)), repository.overrides().first())
        }

    @Test
    fun nullReturnsTheSiteToTheTier() =
        runTest {
            repository.setDesktopMode(ORIGIN, true)
            repository.setDesktopMode(ORIGIN, null)

            assertNull(repository.override(ORIGIN).first())
            assertTrue(repository.overrides().first().isEmpty())
        }

    @Test
    fun overridesListMostRecentFirstAndClear() =
        runTest {
            repository.setDesktopMode("https://a.example", true)
            clock.now = 2_000L
            repository.setDesktopMode("https://b.example", false)

            assertEquals(
                listOf("https://b.example", "https://a.example"),
                repository.overrides().first().map { it.origin },
            )

            repository.clear("https://b.example")
            assertEquals(listOf("https://a.example"), repository.overrides().first().map { it.origin })

            repository.clearAll()
            assertTrue(repository.overrides().first().isEmpty())
        }

    @Test
    fun eachChoiceIsKeptApartUntilNoneIsLeft() =
        runTest {
            repository.setDesktopMode(ORIGIN, true)
            clock.now = 2_000L
            repository.setDarkPages(ORIGIN, false)
            assertEquals(
                SiteOverride(ORIGIN, desktopMode = true, updatedAtEpochMs = 2_000L, darkPages = false),
                repository.override(ORIGIN).first(),
            )

            repository.setDesktopMode(ORIGIN, null)
            assertEquals(
                SiteOverride(ORIGIN, desktopMode = null, updatedAtEpochMs = 2_000L, darkPages = false),
                repository.override(ORIGIN).first(),
            )

            repository.setDarkPages(ORIGIN, null)
            assertTrue(repository.overrides().first().isEmpty())
        }

    @Test
    fun cameraAndMicrophoneAreKeptApartAndLeaveNoRowBehind() =
        runTest {
            repository.setCamera(ORIGIN, true)
            repository.setMicrophone(ORIGIN, false)
            assertEquals(
                SiteOverride(ORIGIN, desktopMode = null, updatedAtEpochMs = 1_000L, camera = true, microphone = false),
                repository.override(ORIGIN).first(),
            )

            repository.setCamera(ORIGIN, null)
            assertEquals(false, repository.override(ORIGIN).first()?.microphone)

            repository.setMicrophone(ORIGIN, null)
            assertTrue(repository.overrides().first().isEmpty())
        }

    private companion object {
        const val ORIGIN = "https://example.com"
    }
}
