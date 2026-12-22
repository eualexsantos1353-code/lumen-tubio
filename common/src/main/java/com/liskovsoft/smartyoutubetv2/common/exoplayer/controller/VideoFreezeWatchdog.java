package com.liskovsoft.smartyoutubetv2.common.exoplayer.controller;

import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;

import com.google.android.exoplayer2.Player;
import com.google.android.exoplayer2.SimpleExoPlayer;
import com.google.android.exoplayer2.decoder.DecoderCounters;
import com.liskovsoft.sharedutils.mylogger.Log;

/**
 * LUMEN: frozen picture fix. Some TV decoders stop putting out frames (or repeat the last ones) while the audio keeps
 * playing. When the position moves on but no new video frame was rendered for a while, seek to the current
 * position: this flushes the decoder and the picture comes back in sync. Limited, so it can never loop.
 */
final class VideoFreezeWatchdog implements Runnable {
    private static final String TAG = VideoFreezeWatchdog.class.getSimpleName();
    private static final long CHECK_MS = 1_000;
    private static final long FROZEN_MS = 2_500; // playback time without a new frame
    private static final long COOLDOWN_MS = 15_000;
    private static final int MAX_FIXES = 4; // per opened video

    private final Handler mHandler = new Handler(Looper.getMainLooper());
    private SimpleExoPlayer mPlayer;
    private int mLastFrames = -1;
    private long mLastFramePositionMs = -1;
    private long mLastFixAt;
    private int mFixes;

    void attach(SimpleExoPlayer player) {
        mPlayer = player;
        reset();
        mHandler.removeCallbacks(this);
        mHandler.postDelayed(this, CHECK_MS);
    }

    /** New video opened */
    void reset() {
        mLastFrames = -1;
        mLastFramePositionMs = -1;
        mFixes = 0;
    }

    void detach() {
        mHandler.removeCallbacks(this);
        mPlayer = null;
    }

    @Override
    public void run() {
        SimpleExoPlayer player = mPlayer;
        if (player == null) {
            return;
        }

        try {
            check(player);
        } catch (Exception e) { // never break playback
            e.printStackTrace();
        }

        mHandler.postDelayed(this, CHECK_MS);
    }

    private void check(SimpleExoPlayer player) {
        DecoderCounters counters = player.getVideoDecoderCounters();
        boolean playing = player.getPlayWhenReady() && player.getPlaybackState() == Player.STATE_READY
                && player.getPlaybackParameters().speed > 0;

        // Video renderer off (audio only / background), paused or buffering: nothing to watch
        if (counters == null || !playing || player.getVideoFormat() == null) {
            mLastFrames = -1;
            return;
        }

        counters.ensureUpdated();
        // Any decoder output counts as "alive": skipped frames mean there's no surface on purpose (background), not a freeze
        int frames = counters.renderedOutputBufferCount + counters.skippedOutputBufferCount + counters.droppedBufferCount;
        long positionMs = player.getCurrentPosition();

        if (frames != mLastFrames || mLastFrames < 0 || positionMs < mLastFramePositionMs) {
            mLastFrames = frames;
            mLastFramePositionMs = positionMs;
            return;
        }

        long now = SystemClock.elapsedRealtime();
        if (positionMs - mLastFramePositionMs >= FROZEN_MS && mFixes < MAX_FIXES && now - mLastFixAt >= COOLDOWN_MS) {
            Log.d(TAG, "Frozen picture at %sms (no frame for %sms). Flushing decoder.", positionMs, positionMs - mLastFramePositionMs);
            mFixes++;
            mLastFixAt = now;
            mLastFrames = -1;
            player.seekTo(positionMs);
        }
    }
}
