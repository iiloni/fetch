package org.iloni.fetch.ui.icons

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathBuilder
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.unit.dp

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

    private fun icon(
        name: String,
        filled: Boolean = false,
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
                stroke = if (filled) null else SolidColor(Color.Black),
                strokeLineWidth = 2f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round,
                pathBuilder = draw,
            ).build()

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
