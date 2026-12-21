package org.iloni.fetch.core.engine.gecko

import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class GeckoFailureTest {
    @Test
    fun aBareThrowableArrivesAsAnExceptionCallersCatch() {
        // As GeckoView's screenshot of a view with no size fails.
        val bare = Throwable("Failed to create bitmap")

        val failure = geckoFailure(bare)

        assertTrue(failure is Exception)
        assertSame(bare, failure.cause)
    }

    @Test
    fun exceptionsAndErrorsPassThroughAsTheyAre() {
        val exception = IllegalArgumentException("width and height must be > 0")
        val error = OutOfMemoryError()

        assertSame(exception, geckoFailure(exception))
        assertSame(error, geckoFailure(error))
    }

    @Test
    fun noReasonStillFailsAsAnException() {
        assertTrue(geckoFailure(null) is IllegalStateException)
    }
}
