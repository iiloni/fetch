package org.iloni.fetch.core.engine

/** Temporary, for comparing in one build: 0 is as before, 1 shortens pages once the keyboard is up, 2 as it starts. */
object KeyboardProbe {
    @Volatile
    var mode = 1
}
