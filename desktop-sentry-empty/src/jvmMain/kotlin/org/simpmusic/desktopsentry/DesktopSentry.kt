package org.simpmusic.desktopsentry

import com.maxrave.domain.data.player.PlayerError

object DesktopSentry {
    fun initialize(
        dsn: String,
        versionName: String,
        isDevBuild: Boolean,
    ) = Unit

    fun captureException(throwable: Throwable) = Unit

    fun captureMessage(message: String) = Unit

    fun capturePlayerError(error: PlayerError) = Unit

    fun endSession() = Unit
}
