package org.iloni.fetch.core.engine.gecko

import android.app.Service
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Binder
import android.os.Handler
import android.os.IBinder
import android.os.Parcel
import android.os.Process
import android.os.RemoteException
import android.os.SharedMemory
import android.system.Os
import android.system.OsConstants
import androidx.core.graphics.createBitmap
import com.caverock.androidsvg.PreserveAspectRatio
import com.caverock.androidsvg.SVG
import org.iloni.fetch.core.engine.EngineFavicon
import java.io.ByteArrayOutputStream
import java.io.File
import kotlin.concurrent.thread

/**
 * Draws one SVG from a website, in a process of its own that Android isolates: it has no permissions, no network
 * and none of Fetch's files. The process ends once [IsolatedSvgIconDrawer] lets go of it, or by itself when the file
 * has it take too much memory. Drawing is on another thread, so nothing in a file can hold that up.
 */
class SvgIconService : Service() {
    override fun onCreate() {
        // Out of memory, any thread may be the one that fails. Android would tell the user that Fetch crashed.
        Thread.setDefaultUncaughtExceptionHandler { _, _ -> endProcess() }
        val handler = Handler(mainLooper)
        // Should Fetch not be there to let go of it.
        handler.postDelayed(::endProcess, LIFETIME_MS)
        // A picture in a small file can take gigabytes in a second, for which Android would close other apps.
        val watch =
            object : Runnable {
                override fun run() {
                    if (ownMemory() > MAX_MEMORY) endProcess() else handler.postDelayed(this, WATCH_EVERY_MS)
                }
            }
        watch.run()
    }

    override fun onBind(intent: Intent): IBinder =
        object : Binder() {
            override fun onTransact(
                code: Int,
                data: Parcel,
                reply: Parcel?,
                flags: Int,
            ): Boolean {
                if (code != DRAW) return super.onTransact(code, data, reply, flags)
                val answer = data.readStrongBinder()
                val file = SharedMemory.CREATOR.createFromParcel(data)
                thread(name = "svg-icon") {
                    Process.setThreadPriority(Process.THREAD_PRIORITY_BACKGROUND)
                    answer.tell(drawSvgIcon(file.use { it.readBytes() }))
                }
                return true
            }
        }

    override fun onDestroy() = endProcess()

    private fun endProcess() = Process.killProcess(Process.myPid())

    /** The bytes only this process has, without what it shares with every app. */
    private fun ownMemory(): Long {
        val (_, resident, shared) = File("/proc/self/statm").readText().split(' ').map { it.trim().toLong() }
        return (resident - shared) * Os.sysconf(OsConstants._SC_PAGESIZE)
    }

    private fun SharedMemory.readBytes(): ByteArray {
        val content = mapReadOnly()
        return ByteArray(size).also {
            content.get(it)
            SharedMemory.unmap(content)
        }
    }

    private fun IBinder.tell(png: ByteArray?) {
        val drawn = Parcel.obtain()
        try {
            drawn.writeByteArray(png)
            transact(DRAWN, drawn, null, IBinder.FLAG_ONEWAY)
        } catch (_: RemoteException) {
            // Fetch is gone, and this process soon will be.
        } finally {
            drawn.recycle()
        }
    }

    internal companion object {
        const val DRAW = IBinder.FIRST_CALL_TRANSACTION
        const val DRAWN = IBinder.FIRST_CALL_TRANSACTION + 1
        private const val LIFETIME_MS = 10_000L
        private const val WATCH_EVERY_MS = 20L

        /** Many times what an icon takes, a picture of a few thousand pixels in it included. */
        private const val MAX_MEMORY = 256L * 1_024 * 1_024
    }
}

/**
 * [file] as a PNG of the size Fetch shows, whatever size it says it has, or null when it is no SVG that can be
 * drawn. It may take forever, and it loads nothing: AndroidSVG leaves other files to a resolver, and there is none.
 */
internal fun drawSvgIcon(file: ByteArray): ByteArray? =
    try {
        val svg = SVG.getFromInputStream(adapted(file).inputStream())
        val width = svg.documentWidth
        val height = svg.documentHeight
        if (svg.documentViewBox == null && width > 0 && height > 0) svg.setDocumentViewBox(0f, 0f, width, height)
        svg.setDocumentWidth("100%")
        svg.setDocumentHeight("100%")
        svg.documentPreserveAspectRatio = PreserveAspectRatio.LETTERBOX
        val icon = createBitmap(EngineFavicon.MAX_SIZE_PX, EngineFavicon.MAX_SIZE_PX)
        svg.renderToCanvas(Canvas(icon))
        ByteArrayOutputStream().also { icon.compress(Bitmap.CompressFormat.PNG, 100, it) }.toByteArray()
    } catch (_: Throwable) {
        // Also what a file nested too deeply or grown too large ends with, which are errors.
        null
    }

/**
 * [file] in words that AndroidSVG draws as browsers do. Real icons have all of these:
 * - Styles under a condition, such as a dark theme. It knows only types of media, and leaves out every style from the
 *   first other condition on. Icons stand on a light plate in either theme, so those for a light one are the ones to use,
 *   and none of those for a screen's size or for less motion.
 * - A color it doesn't know after one it does (`fill:#863BFF;fill:color(display-p3 …)`). It then has neither.
 * - Styles for `g`, an element it calls `group` when it looks for what a style is for.
 */
private fun adapted(file: ByteArray): ByteArray {
    // One byte is one character here and back, whatever the file is written in.
    val text = String(file, Charsets.ISO_8859_1)
    return text
        .replace(CONDITION) { if (isForLight(it.value)) "@media all{" else "@media print{" }
        // Another style in its place, as a rule without any is an error to it.
        .replace(WIDE_COLOR, "unknown:none")
        .replace(STYLES) { styles -> styles.value.replace(GROUP_SELECTOR, "group") }
        .toByteArray(Charsets.ISO_8859_1)
}

private fun isForLight(condition: String): Boolean {
    val theme = THEME.find(condition)?.groupValues?.get(1) ?: return false
    return (theme == "light") != NOT.containsMatchIn(condition)
}

private val CONDITION = Regex("""@media[^{}(]*\([^{}]*\{""")
private val THEME = Regex("""prefers-color-scheme\s*:\s*(light|dark)""")
private val NOT = Regex("""\bnot\b""")
private val WIDE_COLOR = Regex("""(?<=[;"'{\s])(fill|stroke|stop-color)\s*:\s*color\([^)]*\)""")
private val STYLES = Regex("""<style[\s>][^<]*(<!\[CDATA\[.*?]]>[^<]*)?</style""", RegexOption.DOT_MATCHES_ALL)
private val GROUP_SELECTOR = Regex("""(?<=[\s,>+~{}])g(?=[\s,>+~{:.#])""")
