package org.iloni.fetch.core.engine.gecko

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.Binder
import android.os.IBinder
import android.os.Parcel
import android.os.RemoteException
import android.os.SharedMemory
import android.system.ErrnoException
import android.system.OsConstants
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.asExecutor
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull

internal fun interface SvgIconDrawer {
    /** [svg], from any website, as the bytes of a PNG, or null when nothing came of it. */
    suspend fun draw(svg: ByteArray): ByteArray?
}

/**
 * Has an SVG drawn in a process of its own ([SvgIconService]), which ends with the drawing, or after
 * [TIMEOUT_MS] without one. A small file can be made to take forever, or all the memory there is, and nothing
 * can stop a thread that draws one: only its process can be ended.
 *
 * One at a time, so that pages full of such files cannot start many processes.
 */
internal class IsolatedSvgIconDrawer(
    private val context: Context,
    private val worker: CoroutineDispatcher = Dispatchers.IO,
) : SvgIconDrawer {
    private val turn = Mutex()
    private var drawings = 0L

    override suspend fun draw(svg: ByteArray): ByteArray? =
        turn.withLock {
            if (svg.isEmpty()) null else withTimeoutOrNull(TIMEOUT_MS) { answerFor(svg) }
        }

    private suspend fun answerFor(svg: ByteArray): ByteArray? {
        val answer = CompletableDeferred<ByteArray?>()
        val connection =
            object : ServiceConnection {
                override fun onServiceConnected(
                    name: ComponentName,
                    service: IBinder,
                ) {
                    if (!service.request(svg, SvgIconAnswer(answer))) answer.complete(null)
                }

                // It crashed or was killed for its memory. Android would start it again for as long as it is bound.
                override fun onServiceDisconnected(name: ComponentName) {
                    answer.complete(null)
                }

                override fun onBindingDied(name: ComponentName) {
                    answer.complete(null)
                }
            }
        // A new name each time is a new process each time: the one before may still be ending.
        val name = "icon${drawings++}"
        val intent = Intent(context, SvgIconService::class.java)
        try {
            val isBound =
                context.bindIsolatedService(intent, Context.BIND_AUTO_CREATE, name, worker.asExecutor(), connection)
            return if (isBound) answer.await() else null
        } finally {
            // Nothing else holds the service, so this ends its process.
            context.unbindService(connection)
        }
    }

    /** False when the process is gone already, or there is no memory to hand it [svg] in. */
    private fun IBinder.request(
        svg: ByteArray,
        answer: IBinder,
    ): Boolean {
        val request = Parcel.obtain()
        return try {
            // Shared, as a file may be larger than what one call to another process can carry.
            SharedMemory.create("svg-icon", svg.size).use { file ->
                val content = file.mapReadWrite()
                content.put(svg)
                SharedMemory.unmap(content)
                file.setProtect(OsConstants.PROT_READ)
                request.writeStrongBinder(answer)
                file.writeToParcel(request, 0)
                transact(SvgIconService.DRAW, request, null, IBinder.FLAG_ONEWAY)
            }
        } catch (_: RemoteException) {
            false
        } catch (_: ErrnoException) {
            false
        } finally {
            request.recycle()
        }
    }

    private companion object {
        /** Most of it is for a slow device to start a process: drawing an icon takes milliseconds. */
        const val TIMEOUT_MS = 5_000L
    }
}

/** Where the process tells what it drew: a few bytes that are decoded with the same care as any site's icon. */
private class SvgIconAnswer(
    private val answer: CompletableDeferred<ByteArray?>,
) : Binder() {
    override fun onTransact(
        code: Int,
        data: Parcel,
        reply: Parcel?,
        flags: Int,
    ): Boolean {
        if (code != SvgIconService.DRAWN) return super.onTransact(code, data, reply, flags)
        answer.complete(data.createByteArray())
        return true
    }
}
