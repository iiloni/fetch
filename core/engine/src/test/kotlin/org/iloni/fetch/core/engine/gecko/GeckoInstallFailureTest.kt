package org.iloni.fetch.core.engine.gecko

import org.iloni.fetch.core.engine.extensions.InstallPostponedException
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.mozilla.geckoview.WebExtension.InstallException
import org.mozilla.geckoview.WebExtension.InstallException.ErrorCodes

class GeckoInstallFailureTest {
    @Test
    fun aPostponedInstallIsToldApart() {
        val error = installException(ErrorCodes.ERROR_POSTPONED)

        val failure = installFailure(error)

        assertTrue(failure is InstallPostponedException)
        assertSame(error, failure.cause)
    }

    @Test
    fun otherFailuresPassThroughAsTheyAre() {
        listOf(ErrorCodes.ERROR_CORRUPT_FILE, ErrorCodes.ERROR_USER_CANCELED).forEach { code ->
            val error = installException(code)

            assertSame(error, installFailure(error))
        }
    }

    /** GeckoView keeps the constructor that takes a code to itself. */
    private fun installException(code: Int): InstallException =
        InstallException::class.java
            .getDeclaredConstructor(Int::class.javaPrimitiveType)
            .apply { isAccessible = true }
            .newInstance(code)
}
