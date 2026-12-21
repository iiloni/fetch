package org.iloni.fetch.appicon

import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import org.iloni.fetch.R
import org.iloni.fetch.ReleaseChannel

/**
 * An app icon Fetch can wear, one per release channel, in the order builds are released from:
 * a build offers its own channel's icon and those before it. [brand] is the icon as Fetch draws
 * it itself (the wordmark, the picker); the launcher's is on the manifest's alias [alias].
 */
enum class AppIcon(
    internal val alias: String,
    @param:StringRes val label: Int,
    @param:DrawableRes val brand: Int,
) {
    Stable("StableIcon", R.string.settings_channel_stable, R.drawable.ic_brand),
    Preview("PreviewIcon", R.string.channel_preview, R.drawable.ic_brand_preview),
    Dev("DevIcon", R.string.channel_dev, R.drawable.ic_brand_dev),
    ;

    companion object {
        /** The icon a [channel]'s build is installed with: the alias its manifest enables. */
        fun defaultFor(channel: ReleaseChannel): AppIcon =
            when (channel) {
                ReleaseChannel.Stable -> Stable
                ReleaseChannel.Preview -> Preview
                ReleaseChannel.Dev -> Dev
            }

        /** What a [channel]'s build may wear: Stable only itself, Preview also Stable, Dev any. */
        fun choicesFor(channel: ReleaseChannel): List<AppIcon> = entries.filter { it <= defaultFor(channel) }

        /**
         * The manifest's application icon, which Android shows outside the launcher and no
         * switch changes: Stable's on stable and preview, Dev's on dev.
         */
        fun ofApplication(channel: ReleaseChannel): AppIcon = if (channel == ReleaseChannel.Dev) Dev else Stable
    }
}
