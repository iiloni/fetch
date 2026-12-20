package org.iloni.fetch.core.engine

import android.Manifest
import android.net.Uri
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.iloni.fetch.core.engine.testing.FakeEngineSession
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class EngineRequestsTest {
    private val answers = mutableListOf<String>()

    private fun confirm(name: String) =
        EnginePromptRequest.Confirm(
            title = "",
            message = name,
            onResult = { answers += "$name:$it" },
            onDismiss = { answers += "$name:dismissed" },
        )

    @Test
    fun theQueueShowsTheOldestRequestUntilItIsAnswered() {
        val queue = EngineRequestQueue<EnginePromptRequest>()
        val first = confirm("first")
        val second = confirm("second")
        queue.add(first)
        queue.add(second)

        assertSame(first, queue.current.value)
        first.answer(true)
        assertSame(second, queue.current.value)
        second.dismiss()
        assertNull(queue.current.value)
        assertEquals(listOf("first:true", "second:dismissed"), answers)
    }

    @Test
    fun aRequestIsAnsweredOnlyOnce() {
        val request = confirm("once")
        request.answer(false)
        request.answer(true)
        request.dismiss()

        assertTrue(request.isComplete)
        assertEquals(listOf("once:false"), answers)
    }

    @Test
    fun anAnsweredRequestIsNotQueued() {
        val queue = EngineRequestQueue<EnginePromptRequest>()
        val request = confirm("late").also { it.answer(true) }
        queue.add(request)

        assertNull(queue.current.value)
        assertEquals(0, queue.size)
    }

    @Test
    fun dismissAllAnswersEveryPendingRequest() {
        val queue = EngineRequestQueue<EnginePromptRequest>()
        val requests = listOf(confirm("a"), confirm("b"), confirm("c"))
        requests.forEach(queue::add)
        requests[1].answer(true)

        queue.dismissAll()

        assertNull(queue.current.value)
        assertEquals(listOf("b:true", "a:dismissed", "c:dismissed"), answers)
    }

    @Test
    fun dismissAllAlsoAnswersRequestsAskedWhileItRuns() {
        val queue = EngineRequestQueue<EnginePromptRequest>()
        val followUp = confirm("follow-up")
        queue.add(
            EnginePromptRequest.Confirm("", "first", onResult = {}, onDismiss = {
                answers += "first:dismissed"
                queue.add(followUp)
            }),
        )

        queue.dismissAll()

        assertTrue(followUp.isComplete)
        assertEquals(listOf("first:dismissed", "follow-up:dismissed"), answers)
    }

    @Test
    fun aClosedQueueRefusesNewRequests() {
        val queue = EngineRequestQueue<EnginePromptRequest>()
        queue.add(confirm("open"))
        queue.close()
        queue.add(confirm("late"))

        assertNull(queue.current.value)
        assertEquals(listOf("open:dismissed", "late:dismissed"), answers)
    }

    @Test
    fun replacingKeepsThePlaceAndAnswersOnlyOnce() {
        val queue = EngineRequestQueue<EnginePromptRequest>()
        val old = confirm("old")
        val next = confirm("next")
        val updated = confirm("updated")
        queue.add(old)
        queue.add(next)

        queue.replace(old, updated)

        assertTrue(old.isComplete)
        assertSame(updated, queue.current.value)
        updated.answer(true)
        old.answer(false)
        assertSame(next, queue.current.value)
        assertEquals(listOf("updated:true"), answers)
    }

    @Test
    fun closingAFakeSessionDismissesItsRequests() {
        val session = FakeEngineSession()
        val alert = session.showPrompt(EnginePromptRequest.Alert("", "Hi", onDismiss = { answers += "alert" }))
        val permission =
            session.requestPermission(
                EnginePermissionRequest.ContentPermission(
                    host = "maps.example",
                    kinds = setOf(SitePermissionKind.Location),
                    isPrivate = false,
                    onResult = { answers += "location:$it" },
                ),
            )
        assertSame(alert, session.prompt.value)
        assertSame(permission, session.permissionRequest.value)
        assertEquals(2, session.pendingRequests)

        session.close()

        assertEquals(listOf("alert", "location:false"), answers)
        assertNull(session.prompt.value)
        assertNull(session.permissionRequest.value)
    }

    @Test
    fun singleChoicesNeedOneSelectableId() {
        var picked: List<String>? = null
        val choice =
            EnginePromptRequest.Choice(
                title = "",
                message = "",
                mode = ChoiceMode.Single,
                choices =
                    listOf(
                        PromptChoice("x", "X", enabled = false),
                        PromptChoice("g", "Group", children = listOf(PromptChoice("y", "Y"))),
                    ),
                onSelect = { picked = it },
                onDismiss = {},
            )

        choice.select(listOf("x", "g"))
        assertFalse(choice.isComplete)
        choice.select(listOf("y"))
        assertEquals(listOf("y"), picked)
    }

    @Test
    fun multipleChoicesMayBeEmpty() {
        var picked: List<String>? = null
        val choice =
            EnginePromptRequest.Choice("", "", ChoiceMode.Multiple, listOf(PromptChoice("a", "A")), { picked = it }, {})

        choice.select(emptyList())

        assertEquals(emptyList<String>(), picked)
    }

    @Test
    fun selectableIdsFlattenGroupsInOrder() {
        val choices =
            listOf(
                PromptChoice("a", "A"),
                PromptChoice("-", "", isSeparator = true),
                PromptChoice(
                    "g",
                    "G",
                    children = listOf(PromptChoice("b", "B"), PromptChoice("c", "C", enabled = false)),
                ),
                PromptChoice("d", "D"),
            )
        assertEquals(listOf("a", "b", "d"), choices.selectableIds())
    }

    @Test
    fun aSingleFileChooserTakesTheFirstFile() {
        var chosen: List<Uri>? = null
        val chooser =
            EnginePromptRequest.FileChooser("", listOf("image/*"), multiple = false, prefersCapture = false, {
                chosen =
                    it
            }, {})

        chooser.select(listOf(Uri.parse("content://a"), Uri.parse("content://b")))

        assertEquals(listOf(Uri.parse("content://a")), chosen)
    }

    @Test
    fun preciseLocationIsAskedWithApproximate() {
        val location =
            EnginePermissionRequest.AndroidPermissions(listOf(Manifest.permission.ACCESS_FINE_LOCATION), onAnswer = {})
        assertEquals(
            listOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION),
            location.permissionsToRequest,
        )

        val camera = EnginePermissionRequest.AndroidPermissions(listOf(Manifest.permission.CAMERA), onAnswer = {})
        assertEquals(listOf(Manifest.permission.CAMERA), camera.permissionsToRequest)
    }

    @Test
    fun approximateLocationSatisfiesPrecise() {
        val results = mutableListOf<Boolean>()
        EnginePermissionRequest
            .AndroidPermissions(listOf(Manifest.permission.ACCESS_FINE_LOCATION), onAnswer = {
                results +=
                    it
            })
            .onResult(mapOf(Manifest.permission.ACCESS_COARSE_LOCATION to true))
        EnginePermissionRequest
            .AndroidPermissions(listOf(Manifest.permission.CAMERA), onAnswer = { results += it })
            .onResult(mapOf(Manifest.permission.ACCESS_COARSE_LOCATION to true))

        assertEquals(listOf(true, false), results)
    }

    @Test
    fun androidPermissionsAreGrantedOnlyWhenAllAre() {
        val results = mutableListOf<Boolean>()
        val both = listOf(Manifest.permission.CAMERA, Manifest.permission.RECORD_AUDIO)
        EnginePermissionRequest
            .AndroidPermissions(both, onAnswer = { results += it })
            .onResult(mapOf(Manifest.permission.CAMERA to true))
        EnginePermissionRequest
            .AndroidPermissions(both, onAnswer = { results += it })
            .onResult(both.associateWith { true })
        EnginePermissionRequest.AndroidPermissions(both, onAnswer = { results += it }).dismiss()

        assertEquals(listOf(false, true, false), results)
    }
}
