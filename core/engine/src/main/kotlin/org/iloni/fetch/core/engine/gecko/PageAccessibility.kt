package org.iloni.fetch.core.engine.gecko

import android.os.Bundle
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityNodeProvider

/** [page] as it is, telling [onUserInput] before the user acts on it through assistive technology. */
internal class PageAccessibility(
    val page: AccessibilityNodeProvider,
    private val onUserInput: () -> Unit,
) : AccessibilityNodeProvider() {
    override fun performAction(
        virtualViewId: Int,
        action: Int,
        arguments: Bundle?,
    ): Boolean {
        // A screen reader moves its focus to a new page by itself, and that alone never scrolls one.
        if (action !in FOCUS_ACTIONS) onUserInput()
        return page.performAction(virtualViewId, action, arguments)
    }

    override fun createAccessibilityNodeInfo(virtualViewId: Int): AccessibilityNodeInfo? =
        page.createAccessibilityNodeInfo(virtualViewId)

    override fun addExtraDataToAccessibilityNodeInfo(
        virtualViewId: Int,
        info: AccessibilityNodeInfo,
        extraDataKey: String,
        arguments: Bundle?,
    ) = page.addExtraDataToAccessibilityNodeInfo(virtualViewId, info, extraDataKey, arguments)

    override fun findAccessibilityNodeInfosByText(
        text: String,
        virtualViewId: Int,
    ): List<AccessibilityNodeInfo>? = page.findAccessibilityNodeInfosByText(text, virtualViewId)

    override fun findFocus(focus: Int): AccessibilityNodeInfo? = page.findFocus(focus)

    private companion object {
        val FOCUS_ACTIONS =
            setOf(
                AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS,
                AccessibilityNodeInfo.ACTION_CLEAR_ACCESSIBILITY_FOCUS,
            )
    }
}
