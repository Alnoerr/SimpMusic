package com.maxrave.simpmusic.ui.screen.library

import com.maxrave.common.LibraryChipType
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch

internal fun visibleLibraryTabs(
    loggedIn: Boolean,
    localTrackingEnabled: Boolean,
): List<LibraryChipType> =
    LibraryChipType.entries.filter { type ->
        when (type) {
            LibraryChipType.YOUTUBE_MIX_FOR_YOU -> false
            LibraryChipType.YOUTUBE_MUSIC_PLAYLIST -> loggedIn
            LibraryChipType.WRAPPED -> localTrackingEnabled
            else -> true
        }
    }

internal suspend fun synchronizeLibraryPager(
    currentFilter: LibraryChipType,
    tabs: List<LibraryChipType>,
    settingsLoaded: Boolean,
    settledPages: Flow<Int>,
    animateToPage: suspend (Int) -> Unit,
    selectTab: (LibraryChipType) -> Unit,
): Unit = coroutineScope {
    val page = tabs.indexOf(currentFilter)
    if (page < 0) {
        if (settingsLoaded) selectTab(LibraryChipType.YOUR_LIBRARY)
        return@coroutineScope
    }
    // The page can match while its offset is still between tabs; let PagerState check both.
    launch { animateToPage(page) }
    // The first emission belongs to the old selection, not a new swipe.
    settledPages.drop(1).collect { settledPage ->
        tabs.getOrNull(settledPage)?.let { type ->
            if (type != currentFilter) selectTab(type)
        }
    }
}

internal suspend fun reportLibraryPageScroll(
    updates: Flow<Pair<Boolean, Boolean>>,
    onScrolling: (Boolean) -> Unit,
) {
    // Keep activation in the value so returning to a page reports even an unchanged scroll state.
    updates.distinctUntilChanged().collect { (active, onTop) ->
        if (active) onScrolling(onTop)
    }
}
