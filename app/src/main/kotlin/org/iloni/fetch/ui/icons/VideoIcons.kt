package org.iloni.fetch.ui.icons

import androidx.compose.ui.graphics.vector.ImageVector

/** The glyphs of Fetch's controls over a video, on the grid and in the weight of [FetchIcons]. */
internal object VideoIcons {
    /** A picture with something to play on it: Fetch's controls. */
    val Controls: ImageVector by lazy {
        FetchIcons.icon("VideoControls") {
            moveTo(5.5f, 5f)
            lineTo(18.5f, 5f)
            arcTo(2f, 2f, 0f, isMoreThanHalf = false, isPositiveArc = true, x1 = 20.5f, y1 = 7f)
            lineTo(20.5f, 17f)
            arcTo(2f, 2f, 0f, isMoreThanHalf = false, isPositiveArc = true, x1 = 18.5f, y1 = 19f)
            lineTo(5.5f, 19f)
            arcTo(2f, 2f, 0f, isMoreThanHalf = false, isPositiveArc = true, x1 = 3.5f, y1 = 17f)
            lineTo(3.5f, 7f)
            arcTo(2f, 2f, 0f, isMoreThanHalf = false, isPositiveArc = true, x1 = 5.5f, y1 = 5f)
            close()
            moveTo(10.25f, 9f)
            lineTo(15f, 12f)
            lineTo(10.25f, 15f)
            close()
        }
    }

    /** A screen with a small window in its corner. */
    val PictureInPicture: ImageVector by lazy {
        FetchIcons.icon("PictureInPicture") {
            moveTo(9f, 19f)
            lineTo(5.5f, 19f)
            arcTo(2f, 2f, 0f, isMoreThanHalf = false, isPositiveArc = true, x1 = 3.5f, y1 = 17f)
            lineTo(3.5f, 7f)
            arcTo(2f, 2f, 0f, isMoreThanHalf = false, isPositiveArc = true, x1 = 5.5f, y1 = 5f)
            lineTo(18.5f, 5f)
            arcTo(2f, 2f, 0f, isMoreThanHalf = false, isPositiveArc = true, x1 = 20.5f, y1 = 7f)
            lineTo(20.5f, 9f)
            moveTo(13f, 13f)
            lineTo(20.5f, 13f)
            lineTo(20.5f, 19f)
            lineTo(13f, 19f)
            close()
        }
    }

    /** Four corners that turn inward. */
    val LeaveFullscreen: ImageVector by lazy {
        FetchIcons.icon("LeaveFullscreen") {
            moveTo(9f, 4f)
            lineTo(9f, 9f)
            lineTo(4f, 9f)
            moveTo(15f, 4f)
            lineTo(15f, 9f)
            lineTo(20f, 9f)
            moveTo(9f, 20f)
            lineTo(9f, 15f)
            lineTo(4f, 15f)
            moveTo(15f, 20f)
            lineTo(15f, 15f)
            lineTo(20f, 15f)
        }
    }
}
