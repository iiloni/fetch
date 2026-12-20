package org.iloni.fetch.core.data

import androidx.test.core.app.ApplicationProvider

internal fun testDatabase(): FetchDatabase = FetchDatabase.inMemory(ApplicationProvider.getApplicationContext())

/** A clock tests move by hand. */
internal class TestClock(
    var now: Long = 1_000L,
) : () -> Long {
    override fun invoke(): Long = now
}
