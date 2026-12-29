package org.iloni.fetch.e2e

import android.os.SystemClock
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.runner.lifecycle.ActivityLifecycleCallback
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry
import androidx.test.runner.lifecycle.Stage
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import org.iloni.fetch.core.engine.EngineSession
import org.junit.rules.TestWatcher
import org.junit.runner.Description
import java.lang.reflect.Proxy
import java.util.Collections
import java.util.WeakHashMap

/**
 * Where pages are and who moved them, for a failure to explain itself (FET-227): every position Gecko's compositor reports,
 * each time `SelfScrollRepair` acts, and what a page with this [script] says of itself. All of it comes in the order it
 * happened, in ms since 1970, and again after a tap, in `scroll.txt` beside a failure's screenshot.
 *
 * Reflection, so that Fetch itself has none of this. It goes around [fetch], whose screenshot is from before that tap.
 */
class ScrollLog(
    private val site: FixtureSite,
    private val fetch: FetchDriver,
) : TestWatcher() {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val scope = CoroutineScope(Dispatchers.Main.immediate)
    private val lines = Collections.synchronizedList(mutableListOf<String>())
    private val followed = Collections.newSetFromMap(WeakHashMap<EngineSession, Boolean>())
    private var isFollowing = false

    /** From when the activity is there on: it makes the browser, and nothing here may do so before it. */
    private val follow =
        ActivityLifecycleCallback { _, stage ->
            if (stage == Stage.CREATED && !isFollowing) {
                isFollowing = true
                scope.launch {
                    fetch.container.browser.session
                        .collect { session -> session?.let(::follow) }
                }
            }
        }

    /** What a page says of itself, whenever that has changed. */
    fun script(path: String): String {
        site.serve("$path-scroll") { request ->
            lines += request.body
            FixtureSite.Response()
        }
        return """
            (() => {
              const view = visualViewport;
              let last = '';
              const tell = (why) => {
                const now = ['scrollY=' + scrollY, 'pageTop=' + view.pageTop, 'offsetTop=' + view.offsetTop, 'visual=' + view.height,
                  'inner=' + innerHeight, 'document=' + document.documentElement.scrollHeight, 'hidden=' + document.hidden].join(' ');
                if (now === last) return;
                last = now;
                fetch('$path-scroll', { method: 'POST', body: Date.now() + ' page $path (' + why + ') ' + now });
              };
              for (const type of ['scroll', 'resize']) {
                addEventListener(type, () => tell(type));
                view.addEventListener(type, () => tell('visual ' + type));
              }
              document.addEventListener('visibilitychange', () => tell('visibility'));
              setInterval(() => tell('later'), 200);
              tell('start');
            })();
            """.trimIndent()
    }

    override fun starting(description: Description) =
        instrumentation.runOnMainSync { ActivityLifecycleMonitorRegistry.getInstance().addLifecycleCallback(follow) }

    override fun failed(
        e: Throwable,
        description: Description,
    ) {
        runCatching {
            lines += "${System.currentTimeMillis()} a tap"
            fetch.tapPage(0.5f, 0.5f)
            SystemClock.sleep(AFTER_TAP_MS)
        }
        fetch.keepText(
            "scroll.txt",
            synchronized(lines) { lines.sortedBy { it.substringBefore(' ') } }.joinToString("\n"),
        )
    }

    override fun finished(description: Description) =
        instrumentation.runOnMainSync {
            ActivityLifecycleMonitorRegistry.getInstance().removeLifecycleCallback(follow)
            scope.cancel()
        }

    private fun follow(session: EngineSession) {
        if (!followed.add(session)) return
        val name = "tab ${followed.size}"
        // Of what is renamed, the failure should still have the rest.
        runCatching {
            followCompositor(
                session,
                name,
            )
        }.onFailure { note("$name: the compositor cannot be followed: $it") }
        runCatching { followRepair(session, name) }.onFailure { note("$name: the repair cannot be followed: $it") }
    }

    private fun followCompositor(
        session: EngineSession,
        name: String,
    ) {
        val gecko = checkNotNull(session.field("session").get(session))
        val type = Class.forName("org.mozilla.geckoview.GeckoSession\$CompositorScrollDelegate")
        val own = gecko.javaClass.getMethod("getCompositorScrollDelegate").invoke(gecko)
        val listener =
            Proxy.newProxyInstance(type.classLoader, arrayOf(type)) { _, method, arguments ->
                if (method.name == "onScrollChanged") {
                    val update = arguments[1]
                    note(
                        "$name compositor " +
                            listOf(
                                "scrollY",
                                "zoom",
                                "source",
                            ).joinToString(" ") { "$it=${update.field(it).get(update)}" },
                    )
                }
                method.invoke(own, *arguments.orEmpty())
            }
        gecko.javaClass.getMethod("setCompositorScrollDelegate", type).invoke(gecko, listener)
    }

    private fun followRepair(
        session: EngineSession,
        name: String,
    ) {
        val repair = checkNotNull(session.field("selfScroll").get(session))
        val realign = repair.field("realign")

        @Suppress("UNCHECKED_CAST")
        val own = realign.get(repair) as () -> Unit
        realign.set(repair, {
            note("$name repair")
            own()
        })
    }

    private fun Any.field(name: String) = javaClass.getDeclaredField(name).apply { isAccessible = true }

    private fun note(what: String) {
        lines += "${System.currentTimeMillis()} $what"
    }

    private companion object {
        const val AFTER_TAP_MS = 1_500L
    }
}
