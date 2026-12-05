package com.maxrave.simpmusic.ui.screen.library

import com.maxrave.common.LibraryChipType
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class LibraryPagerLogicTest {
    private val tabs = visibleLibraryTabs(loggedIn = true, localTrackingEnabled = true)

    @Test
    fun `swipes follow chip order and skip unavailable tabs`() {
        assertEquals(
            listOf(
                LibraryChipType.YOUR_LIBRARY,
                LibraryChipType.FAVORITE_PLAYLIST,
                LibraryChipType.CHART,
                LibraryChipType.LOCAL_PLAYLIST,
                LibraryChipType.DOWNLOADED_PLAYLIST,
                LibraryChipType.FAVORITE_PODCAST,
            ),
            visibleLibraryTabs(loggedIn = false, localTrackingEnabled = false),
        )
        assertFalse(LibraryChipType.YOUTUBE_MIX_FOR_YOU in tabs)
    }

    @Test
    fun `loading settings does not overwrite a saved gated tab`() = runBlocking {
        for (saved in listOf(LibraryChipType.WRAPPED, LibraryChipType.YOUTUBE_MUSIC_PLAYLIST)) {
            synchronizeLibraryPager(
                currentFilter = saved,
                tabs = visibleLibraryTabs(loggedIn = false, localTrackingEnabled = false),
                settingsLoaded = false,
                settledPages = flowOf(0),
                animateToPage = { error("Do not navigate before the saved tab's setting is known") },
                selectTab = { error("Do not overwrite the saved tab while settings load") },
            )
        }
    }

    @Test
    fun `disabled selected tabs reset the stored selection to your library`() = runBlocking {
        for (saved in listOf(LibraryChipType.WRAPPED, LibraryChipType.YOUTUBE_MUSIC_PLAYLIST)) {
            val selected = mutableListOf<LibraryChipType>()
            synchronizeLibraryPager(
                currentFilter = saved,
                tabs = visibleLibraryTabs(loggedIn = false, localTrackingEnabled = false),
                settingsLoaded = true,
                settledPages = flowOf(0),
                animateToPage = { error("Normalize selection before moving the pager") },
                selectTab = selected::add,
            )
            assertEquals(listOf(LibraryChipType.YOUR_LIBRARY), selected)
        }
    }

    @Test
    fun `saved wrapped tab is restored after settings finish loading`() = runBlocking {
        val pages = mutableListOf<Int>()
        synchronizeLibraryPager(
            currentFilter = LibraryChipType.WRAPPED,
            tabs = tabs,
            settingsLoaded = true,
            settledPages = flowOf(0, tabs.indexOf(LibraryChipType.WRAPPED)),
            animateToPage = { pages.add(it) },
            selectTab = { error("A restored visible tab must not be overwritten") },
        )
        assertEquals(listOf(tabs.indexOf(LibraryChipType.WRAPPED)), pages)
    }

    @Test
    fun `swiping updates selection without writing the initial page`() = runBlocking {
        val selected = mutableListOf<LibraryChipType>()
        synchronizeLibraryPager(
            currentFilter = LibraryChipType.YOUR_LIBRARY,
            tabs = tabs,
            settingsLoaded = true,
            settledPages = flowOf(0, tabs.indexOf(LibraryChipType.FAVORITE_PLAYLIST)),
            animateToPage = {},
            selectTab = selected::add,
        )
        assertEquals(listOf(LibraryChipType.FAVORITE_PLAYLIST), selected)
    }

    @Test
    fun `chip navigation ignores the old page and does not rewrite the requested tab`() = runBlocking {
        val pages = mutableListOf<Int>()
        synchronizeLibraryPager(
            currentFilter = LibraryChipType.CHART,
            tabs = tabs,
            settingsLoaded = true,
            settledPages = flowOf(0, tabs.indexOf(LibraryChipType.CHART)),
            animateToPage = { pages.add(it) },
            selectTab = { error("Programmatic navigation must not overwrite the requested tab") },
        )
        assertEquals(listOf(tabs.indexOf(LibraryChipType.CHART)), pages)
    }

    @Test
    fun `tapping the intermediate page of an interrupted animation still centers it`() = runBlocking {
        withTimeout(5_000) {
            val intermediatePage = tabs.indexOf(LibraryChipType.FAVORITE_PLAYLIST)
            val settled = MutableStateFlow(0)
            val animationStarted = CompletableDeferred<Unit>()
            var currentPage = 0
            var pageOffset = 0f
            val oldNavigation = launch(start = CoroutineStart.UNDISPATCHED) {
                synchronizeLibraryPager(
                    currentFilter = LibraryChipType.CHART,
                    tabs = tabs,
                    settingsLoaded = true,
                    settledPages = settled,
                    animateToPage = {
                        currentPage = intermediatePage
                        pageOffset = 0.25f
                        animationStarted.complete(Unit)
                        awaitCancellation()
                    },
                    selectTab = { error("An interrupted animation must not change selection") },
                )
            }
            animationStarted.await()
            oldNavigation.cancelAndJoin()
            settled.value = currentPage

            val centered = CompletableDeferred<Unit>()
            val newNavigation = launch(start = CoroutineStart.UNDISPATCHED) {
                synchronizeLibraryPager(
                    currentFilter = LibraryChipType.FAVORITE_PLAYLIST,
                    tabs = tabs,
                    settingsLoaded = true,
                    settledPages = settled,
                    animateToPage = { page ->
                        assertEquals(currentPage, page)
                        assertTrue(pageOffset != 0f)
                        pageOffset = 0f
                        centered.complete(Unit)
                    },
                    selectTab = { error("Centering the requested page must not change selection") },
                )
            }
            try {
                centered.await()
                assertEquals(0f, pageOffset)
            } finally {
                newNavigation.cancelAndJoin()
            }
        }
    }

    @Test
    fun `a gesture cancelling the animation does not stop observing subsequent swipes`() = runBlocking {
        withTimeout(5_000) {
            val settled = MutableStateFlow(0)
            val animationCancelled = CompletableDeferred<Unit>()
            val selection = CompletableDeferred<LibraryChipType>()
            val navigation = launch(start = CoroutineStart.UNDISPATCHED) {
                synchronizeLibraryPager(
                    currentFilter = LibraryChipType.CHART,
                    tabs = tabs,
                    settingsLoaded = true,
                    settledPages = settled,
                    animateToPage = {
                        animationCancelled.complete(Unit)
                        throw CancellationException("User took over scrolling")
                    },
                    selectTab = { selection.complete(it) },
                )
            }
            try {
                animationCancelled.await()
                settled.value = tabs.indexOf(LibraryChipType.FAVORITE_PLAYLIST)
                assertEquals(LibraryChipType.FAVORITE_PLAYLIST, selection.await())
            } finally {
                navigation.cancelAndJoin()
            }
        }
    }

    @Test
    fun `incoming page publishes its latest scroll position on activation`() = runBlocking {
        val reported = mutableListOf<Boolean>()
        reportLibraryPageScroll(
            updates = flowOf(
                true to false,
                false to false,
                false to true,
                true to true,
            ),
            onScrolling = reported::add,
        )
        assertEquals(listOf(false, true), reported)
    }

    @Test
    fun `reactivating a page reports even an unchanged scroll position`() = runBlocking {
        val reported = mutableListOf<Boolean>()
        reportLibraryPageScroll(
            updates = flowOf(true to true, false to true, true to true, true to true),
            onScrolling = reported::add,
        )
        assertEquals(listOf(true, true), reported)
    }
}
