package org.iloni.fetch.ui.settings

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import org.iloni.fetch.R
import org.iloni.fetch.core.design.FetchTheme
import org.iloni.fetch.core.design.fetchGlassThick
import org.iloni.fetch.ui.library.SearchField

/**
 * The search that floats over Settings' Browsing data page, apart from the list it filters. The list
 * says through [isOffered] whether it is long enough to search.
 */
@Stable
class SettingsSearch(
    query: String = "",
) {
    var query by mutableStateOf(query)
    var isOffered by mutableStateOf(false)

    internal companion object {
        val Saver = Saver<SettingsSearch, String>(save = { it.query }, restore = { SettingsSearch(it) })
    }
}

/**
 * [search]'s field on glass, while [visible]. Under the picker ([covered]) it fades out but keeps its
 * focus: the keyboard leaving would move the picker under the finger that holds it open.
 */
@Composable
internal fun SettingsSearchPill(
    search: SettingsSearch,
    visible: Boolean,
    covered: Boolean,
    modifier: Modifier = Modifier,
) {
    val motion = FetchTheme.motion
    val shown by animateFloatAsState(if (covered) 0f else 1f, motion.quick(), label = "searchPill")
    AnimatedVisibility(
        visible = visible,
        modifier = modifier.graphicsLayer { alpha = shown },
        enter = fadeIn(motion.quick()),
        exit = fadeOut(motion.quick()),
    ) {
        SearchField(
            query = search.query,
            onQueryChange = { search.query = it },
            hint = stringResource(R.string.site_data_search_hint),
            modifier =
                Modifier
                    .fillMaxWidth()
                    .then(if (covered) Modifier.clearAndSetSemantics {} else Modifier)
                    // Thick, as its hint is muted and the list passes under it.
                    .fetchGlassThick(FetchTheme.glass, FetchTheme.shapes.pill),
        )
    }
}
