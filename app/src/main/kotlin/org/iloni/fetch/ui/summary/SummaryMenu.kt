package org.iloni.fetch.ui.summary

import org.iloni.fetch.ui.browser.MENU_FIND_TAG
import org.iloni.fetch.ui.browser.MenuItem

/** The menu's rows with [summarize] after Find in page, or at the end where that is on the bar. */
internal fun List<MenuItem>.withSummarize(summarize: MenuItem?): List<MenuItem> {
    if (summarize == null) return this
    val find = indexOfFirst { it.tag == MENU_FIND_TAG }
    val at = if (find >= 0) find + 1 else size
    return take(at) + summarize + drop(at)
}

const val MENU_SUMMARIZE_TAG = "menu_summarize"
