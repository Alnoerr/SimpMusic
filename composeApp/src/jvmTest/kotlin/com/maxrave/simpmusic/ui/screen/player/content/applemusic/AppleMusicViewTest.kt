package com.maxrave.simpmusic.ui.screen.player.content.applemusic

import kotlin.test.Test
import kotlin.test.assertEquals

class AppleMusicViewTest {
    @Test
    fun `lyrics preference survives songs without lyrics and resumes when lyrics return`() {
        val preferredView = AppleMusicView.LYRICS
        val displayedViews = listOf(true, false, false, true).map(preferredView::withAvailableLyrics)

        assertEquals(
            listOf(AppleMusicView.LYRICS, AppleMusicView.MAIN, AppleMusicView.MAIN, AppleMusicView.LYRICS),
            displayedViews,
        )
        assertEquals(AppleMusicView.LYRICS, preferredView)
    }

    @Test
    fun `lyrics availability never enables lyrics when the user chose the cover`() {
        for (available in listOf(false, true)) {
            assertEquals(AppleMusicView.MAIN, AppleMusicView.MAIN.withAvailableLyrics(available))
        }
    }

    @Test
    fun `queue selection is preserved regardless of lyrics availability`() {
        for (available in listOf(false, true)) {
            assertEquals(AppleMusicView.QUEUE, AppleMusicView.QUEUE.withAvailableLyrics(available))
        }
    }
}
