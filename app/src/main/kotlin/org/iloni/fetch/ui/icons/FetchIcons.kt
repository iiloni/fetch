package org.iloni.fetch.ui.icons

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathBuilder
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.unit.dp
import kotlin.math.cos
import kotlin.math.sin

/**
 * The bar's glyphs, drawn here on a 24-unit grid with 2-unit round strokes, so they share one
 * weight and need no icon library or third-party license. `Icon` tints them.
 */
object FetchIcons {
    val More: ImageVector by lazy {
        icon("More", filled = true) {
            dot(6f, 12f)
            dot(12f, 12f)
            dot(18f, 12f)
        }
    }

    val Close: ImageVector by lazy {
        icon("Close") {
            moveTo(6.5f, 6.5f)
            lineTo(17.5f, 17.5f)
            moveTo(17.5f, 6.5f)
            lineTo(6.5f, 17.5f)
        }
    }

    val Plus: ImageVector by lazy {
        icon("Plus") {
            moveTo(12f, 5f)
            lineTo(12f, 19f)
            moveTo(5f, 12f)
            lineTo(19f, 12f)
        }
    }

    /** A house with its door: the new tab page. */
    val Home: ImageVector by lazy {
        icon("Home") {
            moveTo(3.5f, 11.5f)
            lineTo(12f, 4f)
            lineTo(20.5f, 11.5f)
            moveTo(6f, 9.5f)
            lineTo(6f, 20f)
            lineTo(18f, 20f)
            lineTo(18f, 9.5f)
            moveTo(10f, 20f)
            lineTo(10f, 14.5f)
            lineTo(14f, 14.5f)
            lineTo(14f, 20f)
        }
    }

    val ArrowForward: ImageVector by lazy {
        icon("ArrowForward") {
            moveTo(5f, 12f)
            lineTo(19f, 12f)
            moveTo(13f, 6f)
            lineTo(19f, 12f)
            lineTo(13f, 18f)
        }
    }

    val ArrowBack: ImageVector by lazy {
        icon("ArrowBack") {
            moveTo(19f, 12f)
            lineTo(5f, 12f)
            moveTo(11f, 6f)
            lineTo(5f, 12f)
            lineTo(11f, 18f)
        }
    }

    /** A circle closing clockwise on an arrowhead. */
    val Refresh: ImageVector by lazy {
        icon("Refresh") {
            moveTo(19f, 12f)
            arcTo(7f, 7f, 0f, isMoreThanHalf = true, isPositiveArc = true, x1 = 16.95f, y1 = 7.05f)
            moveTo(16.6f, 3.1f)
            lineTo(16.95f, 7.05f)
            lineTo(13f, 6.7f)
        }
    }

    /** Two arrows chasing each other round: everything fetched anew. */
    val HardRefresh: ImageVector by lazy {
        icon("HardRefresh") {
            moveTo(5.24f, 10.19f)
            arcTo(7f, 7f, 0f, isMoreThanHalf = false, isPositiveArc = true, x1 = 16.95f, y1 = 7.05f)
            moveTo(16.6f, 3.1f)
            lineTo(16.95f, 7.05f)
            lineTo(13f, 6.7f)
            moveTo(18.76f, 13.81f)
            arcTo(7f, 7f, 0f, isMoreThanHalf = false, isPositiveArc = true, x1 = 7.05f, y1 = 16.95f)
            moveTo(7.4f, 20.9f)
            lineTo(7.05f, 16.95f)
            lineTo(11f, 17.3f)
        }
    }

    val Lock: ImageVector by lazy {
        icon("Lock") {
            roundedRect(6f, 11f, 18f, 20f, radius = 2f)
            moveTo(8.5f, 11f)
            lineTo(8.5f, 8f)
            arcTo(3.5f, 3.5f, 0f, isMoreThanHalf = false, isPositiveArc = true, x1 = 15.5f, y1 = 8f)
            lineTo(15.5f, 11f)
        }
    }

    /** The lock with its shackle open: a page loaded without a secure connection. */
    val LockOpen: ImageVector by lazy {
        icon("LockOpen") {
            roundedRect(6f, 11f, 18f, 20f, radius = 2f)
            moveTo(8.5f, 11f)
            lineTo(8.5f, 7f)
            arcTo(3.5f, 3.5f, 0f, isMoreThanHalf = false, isPositiveArc = true, x1 = 15.5f, y1 = 7f)
        }
    }

    val Search: ImageVector by lazy {
        icon("Search") {
            moveTo(5f, 11f)
            arcTo(6f, 6f, 0f, isMoreThanHalf = true, isPositiveArc = true, x1 = 17f, y1 = 11f)
            arcTo(6f, 6f, 0f, isMoreThanHalf = true, isPositiveArc = true, x1 = 5f, y1 = 11f)
            moveTo(15.5f, 15.5f)
            lineTo(19.5f, 19.5f)
        }
    }

    val Paste: ImageVector by lazy {
        icon("Paste") {
            roundedRect(6f, 5f, 18f, 21f, radius = 2f)
            roundedRect(9f, 3f, 15f, 7f, radius = 1f)
        }
    }

    val Check: ImageVector by lazy {
        icon("Check") {
            moveTo(5f, 12.5f)
            lineTo(10f, 17.5f)
            lineTo(19f, 7f)
        }
    }

    /** A brimmed hat over round glasses: private browsing. */
    val Private: ImageVector by lazy {
        icon("Private") {
            moveTo(3f, 11f)
            lineTo(21f, 11f)
            moveTo(6f, 11f)
            lineTo(8f, 5f)
            lineTo(16f, 5f)
            lineTo(18f, 11f)
            circle(7.5f, 16.5f, 2.5f)
            circle(16.5f, 16.5f, 2.5f)
            moveTo(10f, 16.5f)
            lineTo(14f, 16.5f)
        }
    }

    val ChevronUp: ImageVector by lazy {
        icon("ChevronUp") {
            moveTo(6f, 15f)
            lineTo(12f, 9f)
            lineTo(18f, 15f)
        }
    }

    /** An arrow up to a line: the top of the page. */
    val ToTop: ImageVector by lazy {
        icon("ToTop") {
            moveTo(6f, 5f)
            lineTo(18f, 5f)
            moveTo(12f, 20f)
            lineTo(12f, 10f)
            moveTo(7f, 14.5f)
            lineTo(12f, 9.5f)
            lineTo(17f, 14.5f)
        }
    }

    val ChevronDown: ImageVector by lazy {
        icon("ChevronDown") {
            moveTo(6f, 9f)
            lineTo(12f, 15f)
            lineTo(18f, 9f)
        }
    }

    val ChevronLeft: ImageVector by lazy {
        icon("ChevronLeft") {
            moveTo(15f, 6f)
            lineTo(9f, 12f)
            lineTo(15f, 18f)
        }
    }

    val ChevronRight: ImageVector by lazy {
        icon("ChevronRight") {
            moveTo(9f, 6f)
            lineTo(15f, 12f)
            lineTo(9f, 18f)
        }
    }

    /** Bookmark this page; [StarFilled] once it is. */
    val Star: ImageVector by lazy { icon("Star") { star() } }

    /** Filled and stroked, so it is the same size as [Star]. */
    val StarFilled: ImageVector by lazy { icon("StarFilled", filled = true, stroked = true) { star() } }

    /** Three linked nodes: share. */
    val Share: ImageVector by lazy {
        icon("Share") {
            circle(18f, 5.5f, 2.5f)
            circle(6f, 12f, 2.5f)
            circle(18f, 18.5f, 2.5f)
            moveTo(8.2f, 10.8f)
            lineTo(15.8f, 6.7f)
            moveTo(8.2f, 13.2f)
            lineTo(15.8f, 17.3f)
        }
    }

    /** A ribbon: the Bookmarks list. */
    val Bookmarks: ImageVector by lazy {
        icon("Bookmarks") {
            moveTo(7f, 4f)
            lineTo(17f, 4f)
            lineTo(17f, 20f)
            lineTo(12f, 16f)
            lineTo(7f, 20f)
            close()
        }
    }

    /** An arrow turning back on itself: what was closed comes back. */
    val Undo: ImageVector by lazy {
        icon("Undo") {
            moveTo(9f, 5f)
            lineTo(5f, 9f)
            lineTo(9f, 13f)
            moveTo(5f, 9f)
            lineTo(14.5f, 9f)
            arcTo(5f, 5f, 0f, isMoreThanHalf = false, isPositiveArc = true, x1 = 14.5f, y1 = 19f)
            lineTo(9f, 19f)
        }
    }

    /** A clock: History. */
    val History: ImageVector by lazy {
        icon("History") {
            circle(12f, 12f, 8f)
            moveTo(12f, 8f)
            lineTo(12f, 12f)
            lineTo(15f, 14f)
        }
    }

    /** A monitor on its stand: the desktop site. */
    val Desktop: ImageVector by lazy {
        icon("Desktop") {
            roundedRect(3f, 4f, 21f, 16f, radius = 2f)
            moveTo(12f, 16f)
            lineTo(12f, 20f)
            moveTo(8.5f, 20f)
            lineTo(15.5f, 20f)
        }
    }

    /** Two panes side by side: split view. */
    val SplitView: ImageVector by lazy {
        icon("SplitView") {
            roundedRect(3f, 5f, 21f, 19f, radius = 2.5f)
            moveTo(12f, 5f)
            lineTo(12f, 19f)
        }
    }

    /** A window over the upper part of another: a floating window. */
    val FloatingWindow: ImageVector by lazy {
        icon("FloatingWindow") {
            roundedRect(3f, 4f, 21f, 20f, radius = 2.5f)
            roundedRect(7f, 7.75f, 17f, 13f, radius = 1.25f)
        }
    }

    /** Two panes, one of them crossed out: out of split view. */
    val SplitExit: ImageVector by lazy {
        icon("SplitExit") {
            roundedRect(2.5f, 4.5f, 21.5f, 19.5f, radius = 3f)
            moveTo(8.5f, 4.5f)
            lineTo(8.5f, 19.5f)
            moveTo(12.75f, 9.75f)
            lineTo(17.25f, 14.25f)
            moveTo(17.25f, 9.75f)
            lineTo(12.75f, 14.25f)
        }
    }

    /** Two arrows passing each other: swap sides. */
    val Swap: ImageVector by lazy {
        icon("Swap") {
            moveTo(4f, 8.5f)
            lineTo(20f, 8.5f)
            moveTo(16f, 4.5f)
            lineTo(20f, 8.5f)
            moveTo(20f, 15.5f)
            lineTo(4f, 15.5f)
            moveTo(8f, 19.5f)
            lineTo(4f, 15.5f)
        }
    }

    /** An eye: a look at a page without going there. */
    val Peek: ImageVector by lazy {
        icon("Peek") {
            moveTo(2.5f, 12f)
            quadTo(12f, 0.5f, 21.5f, 12f)
            quadTo(12f, 23.5f, 2.5f, 12f)
            close()
            circle(12f, 12f, 2.75f)
        }
    }

    /** A chevron down onto a pill: put aside in one. */
    val Park: ImageVector by lazy {
        icon("Park") {
            moveTo(7.5f, 5f)
            lineTo(12f, 9.5f)
            lineTo(16.5f, 5f)
            roundedRect(4f, 13.5f, 20f, 20f, radius = 3.25f)
        }
    }

    /** Two arrows out to opposite corners: open to the whole screen. */
    val Expand: ImageVector by lazy {
        icon("Expand") {
            moveTo(13.75f, 10.25f)
            lineTo(20f, 4f)
            moveTo(14f, 4f)
            lineTo(20f, 4f)
            lineTo(20f, 10f)
            moveTo(10.25f, 13.75f)
            lineTo(4f, 20f)
            moveTo(10f, 20f)
            lineTo(4f, 20f)
            lineTo(4f, 14f)
        }
    }

    /** One sheet over another: copy. */
    val Copy: ImageVector by lazy {
        icon("Copy") {
            roundedRect(8.5f, 8.5f, 20f, 20f, radius = 2f)
            moveTo(5f, 15.5f)
            lineTo(4f, 15.5f)
            lineTo(4f, 4f)
            lineTo(15.5f, 4f)
            lineTo(15.5f, 5f)
        }
    }

    /** A prompt and its cursor: the dev console. */
    val Terminal: ImageVector by lazy {
        icon("Terminal") {
            moveTo(4.5f, 6.5f)
            lineTo(10f, 12f)
            lineTo(4.5f, 17.5f)
            moveTo(12.5f, 17.5f)
            lineTo(19.5f, 17.5f)
        }
    }

    /** A globe with its equator and a meridian: a website. */
    val Site: ImageVector by lazy {
        icon("Site") {
            circle(12f, 12f, 9f)
            moveTo(3f, 12f)
            lineTo(21f, 12f)
            moveTo(12f, 3f)
            curveTo(7f, 8f, 7f, 16f, 12f, 21f)
            curveTo(17f, 16f, 17f, 8f, 12f, 3f)
        }
    }

    /** A character beside a Latin letter: translating. */
    val Translate: ImageVector by lazy {
        icon("Translate") {
            moveTo(2.5f, 5.5f)
            lineTo(13.5f, 5.5f)
            moveTo(8f, 3f)
            lineTo(8f, 5.5f)
            moveTo(11f, 5.5f)
            quadTo(9.5f, 11.5f, 3f, 14.5f)
            moveTo(5.5f, 8.5f)
            quadTo(7f, 12f, 11f, 14f)
            moveTo(11.5f, 21f)
            lineTo(16.5f, 10f)
            lineTo(21.5f, 21f)
            moveTo(13.1f, 17.5f)
            lineTo(19.9f, 17.5f)
        }
    }

    /** Lines of text, the last one short. */
    val Summary: ImageVector by lazy {
        icon("Summary") {
            moveTo(5f, 7f)
            lineTo(19f, 7f)
            moveTo(5f, 12f)
            lineTo(19f, 12f)
            moveTo(5f, 17f)
            lineTo(12f, 17f)
        }
    }

    /** A crescent moon: dark pages. */
    val Moon: ImageVector by lazy {
        icon("Moon") {
            moveTo(20.5f, 13f)
            arcTo(8.5f, 8.5f, 0f, isMoreThanHalf = true, isPositiveArc = true, x1 = 11f, y1 = 3.5f)
            arcTo(7f, 7f, 0f, isMoreThanHalf = false, isPositiveArc = false, x1 = 20.5f, y1 = 13f)
            close()
        }
    }

    /** An arrow alone, for inside the downloads' ring. */
    val ArrowDown: ImageVector by lazy {
        icon("ArrowDown") {
            moveTo(12f, 5.5f)
            lineTo(12f, 18.5f)
            moveTo(6.5f, 13f)
            lineTo(12f, 18.5f)
            lineTo(17.5f, 13f)
        }
    }

    val Download: ImageVector by lazy {
        icon("Download") {
            moveTo(12f, 4f)
            lineTo(12f, 15f)
            moveTo(7f, 10f)
            lineTo(12f, 15f)
            lineTo(17f, 10f)
            moveTo(5f, 19.5f)
            lineTo(19f, 19.5f)
        }
    }

    /** An arrow down into a tray: bookmarks coming in from a file. */
    val Import: ImageVector by lazy {
        icon("Import") {
            moveTo(12f, 4f)
            lineTo(12f, 14.5f)
            moveTo(7.5f, 10f)
            lineTo(12f, 14.5f)
            lineTo(16.5f, 10f)
            tray()
        }
    }

    /** An arrow up out of a tray: bookmarks going out to a file. */
    val Export: ImageVector by lazy {
        icon("Export") {
            moveTo(12f, 14.5f)
            lineTo(12f, 4f)
            moveTo(7.5f, 8.5f)
            lineTo(12f, 4f)
            lineTo(16.5f, 8.5f)
            tray()
        }
    }

    /** Two sliders: Settings. */
    val Settings: ImageVector by lazy {
        icon("Settings") {
            moveTo(4f, 8f)
            lineTo(7f, 8f)
            moveTo(13f, 8f)
            lineTo(20f, 8f)
            circle(10f, 8f, 2.5f)
            moveTo(4f, 16f)
            lineTo(11f, 16f)
            moveTo(17f, 16f)
            lineTo(20f, 16f)
            circle(14f, 16f, 2.5f)
        }
    }

    /** A phone with its pill along the bottom: the toolbar. */
    val Toolbar: ImageVector by lazy {
        icon("Toolbar") {
            roundedRect(6f, 3f, 18f, 21f, radius = 2.5f)
            moveTo(9.5f, 17f)
            lineTo(14.5f, 17f)
        }
    }

    /** A sun: appearance. */
    val Appearance: ImageVector by lazy {
        icon("Appearance") {
            circle(12f, 12f, 3.5f)
            for (step in 0 until 8) {
                val angle = Math.toRadians(step * 45.0)
                val x = cos(angle).toFloat()
                val y = sin(angle).toFloat()
                moveTo(12f + x * 6.5f, 12f + y * 6.5f)
                lineTo(12f + x * 8.5f, 12f + y * 8.5f)
            }
        }
    }

    /** A shield: tracking protection. */
    val Shield: ImageVector by lazy {
        icon("Shield") {
            moveTo(12f, 3f)
            lineTo(19f, 6f)
            lineTo(19f, 11.5f)
            curveTo(19f, 15.8f, 16f, 19.2f, 12f, 21f)
            curveTo(8f, 19.2f, 5f, 15.8f, 5f, 11.5f)
            lineTo(5f, 6f)
            close()
        }
    }

    /** A circle struck through: blocking. */
    val Block: ImageVector by lazy {
        icon("Block") {
            circle(12f, 12f, 8.5f)
            moveTo(6f, 6f)
            lineTo(18f, 18f)
        }
    }

    /** A bin: clearing data. */
    val Delete: ImageVector by lazy {
        icon("Delete") {
            moveTo(4f, 7f)
            lineTo(20f, 7f)
            moveTo(9f, 7f)
            lineTo(9f, 4.5f)
            lineTo(15f, 4.5f)
            lineTo(15f, 7f)
            moveTo(6.5f, 7f)
            lineTo(7.5f, 20f)
            lineTo(16.5f, 20f)
            lineTo(17.5f, 7f)
        }
    }

    /** An arrow down in a circle: updates. */
    val Update: ImageVector by lazy {
        icon("Update") {
            circle(12f, 12f, 8.5f)
            moveTo(12f, 7.5f)
            lineTo(12f, 16f)
            moveTo(8.5f, 12.5f)
            lineTo(12f, 16f)
            lineTo(15.5f, 12.5f)
        }
    }

    /** An i in a circle: about. */
    val Info: ImageVector by lazy {
        icon("Info") {
            circle(12f, 12f, 8.5f)
            moveTo(12f, 11f)
            lineTo(12f, 16.5f)
            moveTo(12f, 7.75f)
            lineTo(12f, 7.85f)
        }
    }

    /** A tab with a cross, and another behind it: close them all. */
    val CloseAll: ImageVector by lazy {
        icon("CloseAll") {
            roundedRect(3.5f, 8f, 16f, 20.5f, radius = 2.5f)
            moveTo(7.75f, 12.25f)
            lineTo(11.75f, 16.25f)
            moveTo(11.75f, 12.25f)
            lineTo(7.75f, 16.25f)
            moveTo(8f, 3.5f)
            lineTo(18f, 3.5f)
            arcTo(2.5f, 2.5f, 0f, isMoreThanHalf = false, isPositiveArc = true, x1 = 20.5f, y1 = 6f)
            lineTo(20.5f, 16f)
        }
    }

    /** A checked box; [Deselect] is the empty one. */
    val Select: ImageVector by lazy {
        icon("Select") {
            roundedRect(4f, 4f, 20f, 20f, radius = 3f)
            moveTo(8f, 12.5f)
            lineTo(11f, 15.5f)
            lineTo(16f, 9f)
        }
    }

    val Deselect: ImageVector by lazy { icon("Deselect") { roundedRect(4f, 4f, 20f, 20f, radius = 3f) } }

    /** The bar's tab count without its number. */
    val Tabs: ImageVector by lazy { icon("Tabs") { roundedRect(4f, 4f, 20f, 20f, radius = 5f) } }

    /** Four tabs gathered together. */
    val Group: ImageVector by lazy {
        icon("Group") {
            roundedRect(4f, 4f, 10f, 10f, radius = 1.5f)
            roundedRect(14f, 4f, 20f, 10f, radius = 1.5f)
            roundedRect(4f, 14f, 10f, 20f, radius = 1.5f)
            roundedRect(14f, 14f, 20f, 20f, radius = 1.5f)
        }
    }

    val Play: ImageVector by lazy {
        icon("Play", filled = true, stroked = true) {
            moveTo(8f, 5.5f)
            lineTo(18f, 12f)
            lineTo(8f, 18.5f)
            close()
        }
    }

    val Pause: ImageVector by lazy {
        icon("Pause") {
            moveTo(8.5f, 6f)
            lineTo(8.5f, 18f)
            moveTo(15.5f, 6f)
            lineTo(15.5f, 18f)
        }
    }

    val Stop: ImageVector by lazy {
        icon("Stop", filled = true, stroked = true) { roundedRect(7f, 7f, 17f, 17f, radius = 1.5f) }
    }

    /** The bars of an equalizer: a page is playing. */
    val Playing: ImageVector by lazy {
        icon("Playing") {
            moveTo(5f, 10f)
            lineTo(5f, 14f)
            moveTo(9.67f, 5f)
            lineTo(9.67f, 19f)
            moveTo(14.33f, 8f)
            lineTo(14.33f, 16f)
            moveTo(19f, 10.5f)
            lineTo(19f, 13.5f)
        }
    }

    val Alert: ImageVector by lazy {
        icon("Alert") {
            circle(12f, 12f, 8.5f)
            moveTo(12f, 7.75f)
            lineTo(12f, 12.5f)
            moveTo(12f, 16f)
            lineTo(12f, 16.05f)
        }
    }

    val Folder: ImageVector by lazy { icon("Folder") { folder() } }

    val NewFolder: ImageVector by lazy {
        icon("NewFolder") {
            folder()
            moveTo(12f, 10.5f)
            lineTo(12f, 15.5f)
            moveTo(9.5f, 13f)
            lineTo(14.5f, 13f)
        }
    }

    /** A pencil on its way down to the line it writes on. */
    val Edit: ImageVector by lazy {
        icon("Edit") {
            moveTo(4.5f, 19.5f)
            lineTo(5.5f, 15f)
            lineTo(15.5f, 5f)
            arcTo(2.1f, 2.1f, 0f, isMoreThanHalf = false, isPositiveArc = true, x1 = 19f, y1 = 8.5f)
            lineTo(9f, 18.5f)
            close()
            moveTo(13.25f, 7.25f)
            lineTo(16.75f, 10.75f)
        }
    }

    /** A pushpin, upright. */
    val Pin: ImageVector by lazy { icon("Pin") { pin() } }

    /** The same pin, filled: pinned. */
    val PinFilled: ImageVector by lazy { icon("PinFilled", filled = true, stroked = true) { pin() } }

    /** A pin on a tab: keeps it. Framed, to be told from [Pin], which puts a page on the new tab page. */
    val PinTab: ImageVector by lazy {
        icon("PinTab") {
            moveTo(7.5f, 3.5f)
            lineTo(16.5f, 3.5f)
            arcToRelative(4f, 4f, 0f, false, true, 4f, 4f)
            lineTo(20.5f, 16.5f)
            arcToRelative(4f, 4f, 0f, false, true, -4f, 4f)
            lineTo(7.5f, 20.5f)
            arcToRelative(4f, 4f, 0f, false, true, -4f, -4f)
            lineTo(3.5f, 7.5f)
            arcToRelative(4f, 4f, 0f, false, true, 4f, -4f)
            close()
            moveTo(9.5f, 7.5f)
            lineTo(14.5f, 7.5f)
            moveTo(10.5f, 7.5f)
            lineTo(10.5f, 11f)
            lineTo(8.5f, 13.5f)
            lineTo(15.5f, 13.5f)
            lineTo(13.5f, 11f)
            lineTo(13.5f, 7.5f)
            moveTo(12f, 13.5f)
            lineTo(12f, 16.5f)
        }
    }

    /** A pin struck out: the tab is no longer kept. */
    val UnpinTab: ImageVector by lazy {
        icon("UnpinTab") {
            pin()
            moveTo(4.5f, 4.5f)
            lineTo(19.5f, 19.5f)
        }
    }

    /** A phone with a plus on it: an icon for the page on the home screen. */
    val HomeScreen: ImageVector by lazy {
        icon("HomeScreen") {
            roundedRect(6f, 2.5f, 18f, 21.5f, radius = 2.5f)
            moveTo(12f, 9f)
            lineTo(12f, 15f)
            moveTo(9f, 12f)
            lineTo(15f, 12f)
        }
    }

    private fun PathBuilder.pin() {
        moveTo(8f, 4f)
        lineTo(16f, 4f)
        moveTo(9.5f, 4f)
        lineTo(9.5f, 10f)
        lineTo(6.5f, 14.5f)
        lineTo(17.5f, 14.5f)
        lineTo(14.5f, 10f)
        lineTo(14.5f, 4f)
        moveTo(12f, 14.5f)
        lineTo(12f, 20f)
    }

    private fun icon(
        name: String,
        filled: Boolean = false,
        stroked: Boolean = !filled,
        draw: PathBuilder.() -> Unit,
    ): ImageVector =
        ImageVector
            .Builder(
                name = name,
                defaultWidth = 24.dp,
                defaultHeight = 24.dp,
                viewportWidth = 24f,
                viewportHeight = 24f,
            ).path(
                fill = if (filled) SolidColor(Color.Black) else null,
                stroke = if (stroked) SolidColor(Color.Black) else null,
                strokeLineWidth = 2f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round,
                pathBuilder = draw,
            ).build()

    private fun PathBuilder.folder() {
        moveTo(4f, 7f)
        arcTo(1.5f, 1.5f, 0f, isMoreThanHalf = false, isPositiveArc = true, x1 = 5.5f, y1 = 5.5f)
        lineTo(9.5f, 5.5f)
        lineTo(11.5f, 7.5f)
        lineTo(18.5f, 7.5f)
        arcTo(1.5f, 1.5f, 0f, isMoreThanHalf = false, isPositiveArc = true, x1 = 20f, y1 = 9f)
        lineTo(20f, 17f)
        arcTo(1.5f, 1.5f, 0f, isMoreThanHalf = false, isPositiveArc = true, x1 = 18.5f, y1 = 18.5f)
        lineTo(5.5f, 18.5f)
        arcTo(1.5f, 1.5f, 0f, isMoreThanHalf = false, isPositiveArc = true, x1 = 4f, y1 = 17f)
        close()
    }

    private fun PathBuilder.tray() {
        moveTo(4.5f, 15.5f)
        lineTo(4.5f, 17.5f)
        arcTo(2f, 2f, 0f, isMoreThanHalf = false, isPositiveArc = false, x1 = 6.5f, y1 = 19.5f)
        lineTo(17.5f, 19.5f)
        arcTo(2f, 2f, 0f, isMoreThanHalf = false, isPositiveArc = false, x1 = 19.5f, y1 = 17.5f)
        lineTo(19.5f, 15.5f)
    }

    private fun PathBuilder.star() {
        moveTo(12f, 3.5f)
        lineTo(14.6f, 8.9f)
        lineTo(20.5f, 9.7f)
        lineTo(16.2f, 13.7f)
        lineTo(17.3f, 19.6f)
        lineTo(12f, 16.8f)
        lineTo(6.7f, 19.6f)
        lineTo(7.8f, 13.7f)
        lineTo(3.5f, 9.7f)
        lineTo(9.4f, 8.9f)
        close()
    }

    private fun PathBuilder.dot(
        x: Float,
        y: Float,
        radius: Float = 1.75f,
    ) {
        moveTo(x - radius, y)
        arcTo(radius, radius, 0f, isMoreThanHalf = true, isPositiveArc = true, x1 = x + radius, y1 = y)
        arcTo(radius, radius, 0f, isMoreThanHalf = true, isPositiveArc = true, x1 = x - radius, y1 = y)
        close()
    }

    private fun PathBuilder.circle(
        x: Float,
        y: Float,
        radius: Float,
    ) {
        moveTo(x - radius, y)
        arcTo(radius, radius, 0f, isMoreThanHalf = true, isPositiveArc = true, x1 = x + radius, y1 = y)
        arcTo(radius, radius, 0f, isMoreThanHalf = true, isPositiveArc = true, x1 = x - radius, y1 = y)
    }

    private fun PathBuilder.roundedRect(
        left: Float,
        top: Float,
        right: Float,
        bottom: Float,
        radius: Float,
    ) {
        moveTo(left + radius, top)
        lineTo(right - radius, top)
        arcTo(radius, radius, 0f, isMoreThanHalf = false, isPositiveArc = true, x1 = right, y1 = top + radius)
        lineTo(right, bottom - radius)
        arcTo(radius, radius, 0f, isMoreThanHalf = false, isPositiveArc = true, x1 = right - radius, y1 = bottom)
        lineTo(left + radius, bottom)
        arcTo(radius, radius, 0f, isMoreThanHalf = false, isPositiveArc = true, x1 = left, y1 = bottom - radius)
        lineTo(left, top + radius)
        arcTo(radius, radius, 0f, isMoreThanHalf = false, isPositiveArc = true, x1 = left + radius, y1 = top)
        close()
    }
}
