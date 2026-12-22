/**
 * Tubio Music / Convx Project (C) 2026
 * Licensed under GPL-3.0 | See git history for contributors
 */

package com.convx.music.ui.tv

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.view.KeyEvent as AndroidKeyEvent
import com.convx.music.BuildConfig

/**
 * Integration bridge between Tubio (YouTube TV) and Tubio Music (embedded or companion).
 */
object TubioBridge {
    interface EmbeddedCallbacks {
        fun openVideo(context: Context, videoId: String)
        fun pauseVideo(context: Context)

        /**
         * The active Tubio colour scheme as ARGB ints, in this order: background, glass fill,
         * light glass fill, panel fill, capsule fill, accent. Null keeps Tubio Music on Graphite.
         */
        fun paletteColors(context: Context): IntArray?

        /** True when the user switched the Tubio logo off in Tubio's Settings > Appearance. */
        fun hideLogo(context: Context): Boolean

        /** Shows the TV code a phone enters in YouTube Music ("Link with TV code"), same flow as in Tubio's cast settings. */
        fun linkPhone(context: Context)
    }

    /** One song or playlist of the Tubio account. */
    data class AccountItem(
        val id: String,
        val title: String,
        val subtitle: String,
        val thumbnail: String?,
        val durationSeconds: Int,
    )

    /**
     * The account of the current Tubio profile (TV QR sign-in). Its tokens are only accepted by
     * Tubio's TV client, so the host app does these calls. Everything below [openSignIn] blocks on
     * the network and must run off the main thread.
     */
    interface AccountProvider {
        fun isSignedIn(): Boolean
        fun openSignIn(context: Context)
        fun likedSongs(): List<AccountItem>
        fun playlists(): List<AccountItem>
        fun playlistTracks(playlistId: String): List<AccountItem>
        fun setLiked(videoId: String, liked: Boolean)
        fun addToPlaylist(playlistId: String, videoId: String)
        fun setSubscribed(channelId: String, subscribed: Boolean)
    }

    @JvmStatic
    @Volatile
    var account: AccountProvider? = null

    const val EXTRA_FROM_TUBIO = "app.tubio.extra.FROM_TUBIO"
    const val EXTRA_TUBIO_PACKAGE = "app.tubio.extra.TUBIO_PACKAGE"
    const val EXTRA_VIDEO_ID = "app.tubio.extra.VIDEO_ID"
    const val EXTRA_PLAYLIST_ID = "app.tubio.extra.PLAYLIST_ID"

    private const val PKG_RELEASE = "app.lumen.tubio"
    private const val PKG_DEBUG = "app.lumen.tubio.debug"

    @JvmStatic
    @Volatile
    var embeddedCallbacks: EmbeddedCallbacks? = null

    @JvmStatic
    val isEmbedded: Boolean
        get() = embeddedCallbacks != null

    fun findTubioPackage(context: Context, preferredPackage: String? = null): String? {
        if (isEmbedded) return context.packageName

        val pm = context.packageManager
        val candidates = buildList {
            if (!preferredPackage.isNullOrBlank() &&
                (preferredPackage == PKG_RELEASE || preferredPackage == PKG_DEBUG)
            ) {
                add(preferredPackage)
            }
            if (BuildConfig.DEBUG) {
                add(PKG_DEBUG)
                add(PKG_RELEASE)
            } else {
                add(PKG_RELEASE)
                add(PKG_DEBUG)
            }
        }.distinct()

        return candidates.firstOrNull { pkg ->
            pm.getLaunchIntentForPackage(pkg) != null
        }
    }

    fun pauseVideoPlayback(context: Context) {
        val callbacks = embeddedCallbacks ?: return
        if (Looper.myLooper() == Looper.getMainLooper()) {
            callbacks.pauseVideo(context)
        } else {
            Handler(Looper.getMainLooper()).post { callbacks.pauseVideo(context) }
        }
    }

    fun openTubio(context: Context, preferredPackage: String? = null): Boolean {
        if (isEmbedded) {
            if (context is Activity) {
                context.finish()
                return true
            }
        }
        val pkg = findTubioPackage(context, preferredPackage) ?: return false
        val launchIntent = context.packageManager.getLaunchIntentForPackage(pkg) ?: return false
        launchIntent.addFlags(
            Intent.FLAG_ACTIVITY_NEW_TASK or
                Intent.FLAG_ACTIVITY_REORDER_TO_FRONT or
                Intent.FLAG_ACTIVITY_CLEAR_TOP
        )
        return runCatching {
            context.startActivity(launchIntent)
            true
        }.getOrDefault(false)
    }

    fun openVideoInTubio(
        context: Context,
        videoId: String,
        preferredPackage: String? = null,
    ): Boolean {
        val callbacks = embeddedCallbacks
        if (callbacks != null) {
            com.convx.music.TubioMusicRuntime.pausePlayback()
            val launchVideo = Runnable {
                callbacks.openVideo(context, videoId)
                if (context is Activity) {
                    context.finish()
                }
            }
            if (Looper.myLooper() == Looper.getMainLooper()) {
                launchVideo.run()
            } else {
                Handler(Looper.getMainLooper()).post(launchVideo)
            }
            return true
        }

        val pkg = findTubioPackage(context, preferredPackage) ?: return false
        val intent = Intent(
            Intent.ACTION_VIEW,
            Uri.parse("https://www.youtube.com/watch?v=$videoId"),
        ).apply {
            setPackage(pkg)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        }
        return runCatching {
            context.startActivity(intent)
            true
        }.getOrDefault(false)
    }
}

/** Handles global Android TV remote media keys (Play/Pause, Next, Previous, Stop). */
fun handleTvMediaKeyEvent(
    nativeEvent: AndroidKeyEvent,
    onPlayPause: () -> Unit,
    onPlay: () -> Unit,
    onPause: () -> Unit,
    onNext: () -> Unit,
    onPrevious: () -> Unit,
    onStop: () -> Unit,
): Boolean {
    if (nativeEvent.action != AndroidKeyEvent.ACTION_DOWN || nativeEvent.repeatCount > 0) {
        return false
    }
    return when (nativeEvent.keyCode) {
        AndroidKeyEvent.KEYCODE_MEDIA_PLAY_PAUSE -> {
            onPlayPause()
            true
        }
        AndroidKeyEvent.KEYCODE_MEDIA_PLAY -> {
            onPlay()
            true
        }
        AndroidKeyEvent.KEYCODE_MEDIA_PAUSE -> {
            onPause()
            true
        }
        AndroidKeyEvent.KEYCODE_MEDIA_NEXT -> {
            onNext()
            true
        }
        AndroidKeyEvent.KEYCODE_MEDIA_PREVIOUS -> {
            onPrevious()
            true
        }
        AndroidKeyEvent.KEYCODE_MEDIA_STOP -> {
            onStop()
            true
        }
        else -> false
    }
}
