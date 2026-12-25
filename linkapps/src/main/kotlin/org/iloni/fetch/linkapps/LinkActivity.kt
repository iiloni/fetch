package org.iloni.fetch.linkapps

import android.app.Activity
import android.os.Bundle
import android.widget.TextView

/** Shows the address it was opened with, for a test to read. */
class LinkActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val address =
            TextView(this).apply {
                text = intent.dataString
                fitsSystemWindows = true
            }
        setContentView(address)
    }
}
