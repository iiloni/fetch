package org.iloni.fetch.appicon

import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.util.Log
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.iloni.fetch.ReleaseChannel

/**
 * The app icon switcher. Each [AppIcon] is a launcher entry in the manifest (an `activity-alias`
 * of `MainActivity`) and the chosen one is the entry left enabled. Android keeps that choice, so
 * it is stored nowhere else.
 */
class AppIcons internal constructor(
    channel: ReleaseChannel,
    private val entries: LauncherEntries,
) {
    constructor(context: Context, channel: ReleaseChannel) : this(channel, PackageLauncherEntries(context))

    private val default = AppIcon.defaultFor(channel)
    private val application = AppIcon.ofApplication(channel)

    /** The icons this build offers; with only one, there is nothing to switch. */
    val choices: List<AppIcon> = AppIcon.choicesFor(channel)

    private val selected = MutableStateFlow(shown())

    /** The icon on the home screen, which Fetch also wears inside. */
    val current: StateFlow<AppIcon> = selected.asStateFlow()

    /** The icon a splash must be told to show for [icon], or null when Android picks it unaided. */
    internal fun splashOverride(icon: AppIcon): AppIcon? = icon.takeIf { it != application }

    /**
     * Puts [icon] on the home screen in place of the others, and says whether it is there. The
     * chosen entry is enabled before the others are disabled, and a failure on the way restores
     * the entries as they were, so there is always one to open Fetch from.
     *
     * @throws IllegalArgumentException for an icon this build does not offer.
     */
    fun select(icon: AppIcon): Boolean {
        require(icon in choices) { "This build does not offer the $icon icon." }
        if (AppIcon.entries.any { isShown(it) != (it == icon) }) {
            val before = AppIcon.entries.sortedByDescending(::isShown).map { it to entries.state(it) }
            val after =
                listOf(icon to PackageManager.COMPONENT_ENABLED_STATE_ENABLED) +
                    (AppIcon.entries - icon).map { it to PackageManager.COMPONENT_ENABLED_STATE_DISABLED }
            try {
                entries.set(after)
            } catch (error: RuntimeException) {
                Log.w(LOG_TAG, "Changing the app icon failed", error)
                restore(before)
                selected.value = shown()
                return false
            }
        }
        selected.value = icon
        return true
    }

    private fun shown(): AppIcon = choices.firstOrNull(::isShown) ?: default

    private fun restore(states: List<Pair<AppIcon, Int>>) {
        try {
            entries.set(states)
        } catch (error: RuntimeException) {
            // The chosen entry or an old one is still enabled: each is set before any is disabled.
            Log.w(LOG_TAG, "Restoring the app icon failed", error)
        }
    }

    private fun isShown(icon: AppIcon): Boolean =
        when (entries.state(icon)) {
            PackageManager.COMPONENT_ENABLED_STATE_ENABLED -> true
            PackageManager.COMPONENT_ENABLED_STATE_DEFAULT -> icon == default
            else -> false
        }

    private companion object {
        const val LOG_TAG = "FetchAppIcons"
    }
}

/** The manifest's launcher entries and their `COMPONENT_ENABLED_STATE_*`, as Android keeps them. */
internal interface LauncherEntries {
    fun state(icon: AppIcon): Int

    /** Sets [states] in order, all or nothing where Android can. */
    fun set(states: List<Pair<AppIcon, Int>>)
}

private class PackageLauncherEntries(
    context: Context,
) : LauncherEntries {
    private val packages = context.packageManager
    private val packageName = context.packageName

    // The aliases' class names take the manifest's namespace, which the application ID extends.
    private fun component(icon: AppIcon) = ComponentName(packageName, "$NAMESPACE.${icon.alias}")

    override fun state(icon: AppIcon): Int = packages.getComponentEnabledSetting(component(icon))

    override fun set(states: List<Pair<AppIcon, Int>>) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            // One change, so the launcher swaps the icon rather than showing two or none.
            packages.setComponentEnabledSettings(
                states.map { (icon, state) ->
                    PackageManager.ComponentEnabledSetting(component(icon), state, PackageManager.DONT_KILL_APP)
                },
            )
        } else {
            for ((icon, state) in states) {
                packages.setComponentEnabledSetting(component(icon), state, PackageManager.DONT_KILL_APP)
            }
        }
    }

    private companion object {
        const val NAMESPACE = "org.iloni.fetch"
    }
}
