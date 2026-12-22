package org.iloni.fetch.core.engine.gecko

import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.test.runTest
import org.iloni.fetch.core.engine.SitePermission
import org.iloni.fetch.core.engine.SitePermissionChoice
import org.iloni.fetch.core.engine.SitePermissionKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.mozilla.geckoview.GeckoSession.PermissionDelegate
import org.mozilla.geckoview.GeckoSession.PermissionDelegate.ContentPermission

private const val MAPS = "https://maps.example"
private const val NEWS = "https://news.example"
private const val LOGIN = "https://login.example"

/** Site permissions over a store that behaves as GeckoView's `StorageController` does. */
@RunWith(AndroidJUnit4::class)
class GeckoSitePermissionsTest {
    /** [gecko] holds what Gecko granted by itself, which is read like the rest but never written. */
    private class Store : PermissionStore {
        val rows = mutableListOf<StoredPermission>()
        val gecko = mutableListOf<StoredPermission>()
        val cleared = mutableListOf<String>()

        override suspend fun all() = (rows + gecko).filter { it.value != ContentPermission.VALUE_PROMPT }

        override suspend fun of(
            uri: String,
            privateMode: Boolean,
        ) = (rows + gecko).filter { it.uri == uri && it.privateMode == privateMode }

        override fun set(
            row: StoredPermission,
            value: Int,
        ) {
            rows.removeAll { it.copy(value = 0) == row.copy(value = 0) }
            rows += row.copy(value = value)
        }

        override suspend fun clearHost(host: String) {
            cleared += host
            for (list in listOf(rows, gecko)) list.removeAll { it.uri.endsWith(host) }
        }
    }

    private val store = Store()
    private val permissions = GeckoSitePermissions(store)

    private fun location(
        site: String,
        value: Int,
        isPrivate: Boolean = false,
    ) = StoredPermission(site, PermissionDelegate.PERMISSION_GEOLOCATION, value, isPrivate)

    @Test
    fun allListsAnsweredSitesAndOneSitesShowsWhatItAskedFor() =
        runTest {
            store.rows += location(MAPS, ContentPermission.VALUE_ALLOW)
            store.rows += location(NEWS, ContentPermission.VALUE_PROMPT)

            assertEquals(
                listOf(SitePermission(MAPS, SitePermissionKind.Location, SitePermissionChoice.Allow)),
                permissions.all(),
            )
            assertEquals(
                listOf(SitePermission(NEWS, SitePermissionKind.Location, SitePermissionChoice.Ask)),
                permissions.of(NEWS, isPrivate = false),
            )
        }

    @Test
    fun answersFetchGivesByPolicyAndAddressesThatAreNoSiteAreNotListed() =
        runTest {
            store.rows +=
                StoredPermission(
                    MAPS,
                    PermissionDelegate.PERMISSION_AUTOPLAY_INAUDIBLE,
                    ContentPermission.VALUE_ALLOW,
                )
            store.rows += location("moz-extension://abc", ContentPermission.VALUE_ALLOW)
            assertTrue(permissions.all().isEmpty())
        }

    @Test
    fun aChoiceReplacesTheAnswerForThatBrowsingAlone() =
        runTest {
            store.rows += location(MAPS, ContentPermission.VALUE_ALLOW)
            store.rows += location(MAPS, ContentPermission.VALUE_ALLOW, isPrivate = true)

            permissions.set(permissions.of(MAPS, isPrivate = true).single(), SitePermissionChoice.Block)
            assertEquals(SitePermissionChoice.Block, permissions.of(MAPS, isPrivate = true).single().choice)
            assertEquals(SitePermissionChoice.Allow, permissions.of(MAPS, isPrivate = false).single().choice)

            permissions.set(permissions.of(MAPS, isPrivate = false).single(), SitePermissionChoice.Ask)
            assertEquals(SitePermissionChoice.Ask, permissions.of(MAPS, isPrivate = false).single().choice)
            assertTrue(store.cleared.isEmpty())
        }

    @Test
    fun revokingCookiesGeckoAllowedByItselfClearsThemAndKeepsTheRest() =
        runTest {
            val cookies =
                StoredPermission(
                    NEWS,
                    PermissionDelegate.PERMISSION_STORAGE_ACCESS,
                    ContentPermission.VALUE_ALLOW,
                    thirdPartyOrigin = LOGIN,
                )
            store.gecko += cookies
            store.rows += location(NEWS, ContentPermission.VALUE_DENY)
            val shown = permissions.of(NEWS, isPrivate = false).first { it.kind == SitePermissionKind.StorageAccess }
            assertEquals(LOGIN, shown.thirdPartyUrl)

            permissions.set(shown, SitePermissionChoice.Block)
            val after = permissions.of(NEWS, isPrivate = false).associate { it.kind to it.choice }
            assertEquals(
                mapOf(
                    SitePermissionKind.StorageAccess to SitePermissionChoice.Block,
                    SitePermissionKind.Location to SitePermissionChoice.Block,
                ),
                after,
            )
            assertEquals(listOf("news.example"), store.cleared)
        }

    @Test
    fun theStoredAnswerIsFoundForTheSiteTheBrowsingAndTheEmbeddedSiteThatAsks() =
        runTest {
            store.rows += location(MAPS, ContentPermission.VALUE_DENY)
            store.rows +=
                StoredPermission(
                    NEWS,
                    PermissionDelegate.PERMISSION_STORAGE_ACCESS,
                    ContentPermission.VALUE_ALLOW,
                    thirdPartyOrigin = LOGIN,
                )

            suspend fun ask(
                site: String,
                kind: SitePermissionKind,
                isPrivate: Boolean = false,
                thirdParty: String? = null,
            ) = permissions.choiceFor(PermissionQuestion(site, kind, isPrivate, thirdParty))

            assertEquals(SitePermissionChoice.Block, ask(MAPS, SitePermissionKind.Location))
            assertEquals(SitePermissionChoice.Ask, ask(MAPS, SitePermissionKind.Location, isPrivate = true))
            assertEquals(SitePermissionChoice.Ask, ask(NEWS, SitePermissionKind.Location))
            val cookies = SitePermissionKind.StorageAccess
            assertEquals(SitePermissionChoice.Allow, ask(NEWS, cookies, thirdParty = "https://sso.login.example"))
            assertEquals(SitePermissionChoice.Ask, ask(NEWS, cookies, thirdParty = "https://notlogin.example"))
        }
}
