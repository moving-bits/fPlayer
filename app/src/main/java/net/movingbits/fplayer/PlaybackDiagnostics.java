package net.movingbits.fplayer;

import android.os.SystemClock;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.annotation.OptIn;
import androidx.media3.common.C;
import androidx.media3.common.MediaItem;
import androidx.media3.common.PlaybackException;
import androidx.media3.common.Player;
import androidx.media3.common.util.UnstableApi;
import androidx.media3.exoplayer.ExoPlayer;
import androidx.media3.exoplayer.analytics.AnalyticsListener;
import androidx.media3.exoplayer.audio.AudioSink;

import java.util.Locale;

/**
 * Temporary: logs the playback events that can explain a short segment being heard twice via
 * Bluetooth. An audio track created in the middle of a file means that the player has flushed its
 * output and continued at the reported position. Media3 reports no position discontinuity if that
 * position did not change, so the audio track events are the reliable sign.
 */
@OptIn(markerClass = UnstableApi.class)
final class PlaybackDiagnostics implements AnalyticsListener {

    /** Position and clock may differ by this much between two samples without being logged. */
    private static final long MAX_DRIFT_MS = 200;

    private final ExoPlayer player;
    private long samplePositionMs = C.TIME_UNSET;
    private long sampleTimeMs;

    PlaybackDiagnostics(final ExoPlayer player) {
        this.player = player;
    }

    /** Compares the progress of the position with the clock; called regularly during playback. */
    void checkProgress() {
        final long positionMs = player.getCurrentPosition();
        final long timeMs = SystemClock.elapsedRealtime();
        if (samplePositionMs != C.TIME_UNSET) {
            final long expectedMs = (long) ((timeMs - sampleTimeMs) * player.getPlaybackParameters().speed);
            final long driftMs = positionMs - samplePositionMs - expectedMs;
            if (Math.abs(driftMs) > MAX_DRIFT_MS) {
                log(String.format(Locale.ROOT, "position drift %+d ms within %d ms", driftMs, timeMs - sampleTimeMs));
            }
        }
        samplePositionMs = positionMs;
        sampleTimeMs = timeMs;
    }

    /** Adds the playlist index and the position, but no file names. */
    private void log(final String message) {
        final long positionMs = player.getCurrentPosition();
        RemoteDiagnostics.add(String.format(Locale.ROOT, "%s [#%d %d:%06.3f]", message,
                player.getCurrentMediaItemIndex() + 1, positionMs / 60_000, positionMs % 60_000 / 1000.0));
    }

    @Override
    public void onAudioTrackInitialized(@NonNull final EventTime eventTime,
                                        @NonNull final AudioSink.AudioTrackConfig config) {
        log("audio track created, " + config.sampleRate + " Hz, buffer " + config.bufferSize);
    }

    @Override
    public void onAudioTrackReleased(@NonNull final EventTime eventTime,
                                     @NonNull final AudioSink.AudioTrackConfig config) {
        log("audio track released");
    }

    @Override
    public void onAudioUnderrun(@NonNull final EventTime eventTime, final int bufferSize, final long bufferSizeMs,
                                final long elapsedSinceLastFeedMs) {
        log("audio underrun, buffer " + bufferSizeMs + " ms, last fed " + elapsedSinceLastFeedMs + " ms ago");
    }

    @Override
    public void onAudioSinkError(@NonNull final EventTime eventTime, @NonNull final Exception error) {
        log("audio sink error " + error);
    }

    @Override
    public void onAudioCodecError(@NonNull final EventTime eventTime, @NonNull final Exception error) {
        log("audio codec error " + error);
    }

    @Override
    public void onAudioDecoderInitialized(@NonNull final EventTime eventTime, @NonNull final String decoderName,
                                          final long initializedTimestampMs, final long initializationDurationMs) {
        log("decoder " + decoderName);
    }

    @Override
    public void onPlayerError(@NonNull final EventTime eventTime, @NonNull final PlaybackException error) {
        log("player error " + error.getErrorCodeName());
    }

    @Override
    public void onPositionDiscontinuity(@NonNull final EventTime eventTime,
                                        @NonNull final Player.PositionInfo oldPosition,
                                        @NonNull final Player.PositionInfo newPosition, final int reason) {
        samplePositionMs = C.TIME_UNSET;
        log("position #" + (oldPosition.mediaItemIndex + 1) + " " + oldPosition.positionMs + " ms -> #"
                + (newPosition.mediaItemIndex + 1) + " " + newPosition.positionMs + " ms, " + discontinuityName(reason));
    }

    @Override
    public void onMediaItemTransition(@NonNull final EventTime eventTime, @Nullable final MediaItem mediaItem,
                                      final int reason) {
        samplePositionMs = C.TIME_UNSET;
    }

    @Override
    public void onIsPlayingChanged(@NonNull final EventTime eventTime, final boolean isPlaying) {
        samplePositionMs = C.TIME_UNSET;
        log(isPlaying ? "playing" : "not playing");
    }

    @Override
    public void onPlayWhenReadyChanged(@NonNull final EventTime eventTime, final boolean playWhenReady, final int reason) {
        log("playWhenReady " + playWhenReady + ", " + playWhenReadyReasonName(reason));
    }

    @Override
    public void onPlaybackSuppressionReasonChanged(@NonNull final EventTime eventTime, final int reason) {
        log("suppression " + (reason == Player.PLAYBACK_SUPPRESSION_REASON_NONE ? "none"
                : reason == Player.PLAYBACK_SUPPRESSION_REASON_TRANSIENT_AUDIO_FOCUS_LOSS ? "audio focus" : reason));
    }

    @Override
    public void onPlaybackStateChanged(@NonNull final EventTime eventTime, final int state) {
        log("state " + (state == Player.STATE_IDLE ? "idle" : state == Player.STATE_BUFFERING ? "buffering"
                : state == Player.STATE_READY ? "ready" : "ended"));
    }

    @Override
    public void onTimelineChanged(@NonNull final EventTime eventTime, final int reason) {
        if (reason == Player.TIMELINE_CHANGE_REASON_PLAYLIST_CHANGED) {
            log("playlist changed, " + player.getMediaItemCount() + " items");
        }
    }

    @Override
    public void onRepeatModeChanged(@NonNull final EventTime eventTime, final int repeatMode) {
        log("repeat mode " + repeatMode);
    }

    @Override
    public void onShuffleModeChanged(@NonNull final EventTime eventTime, final boolean shuffleModeEnabled) {
        log("shuffle " + shuffleModeEnabled);
    }

    private static String discontinuityName(final int reason) {
        switch (reason) {
            case Player.DISCONTINUITY_REASON_AUTO_TRANSITION:
                return "next track";
            case Player.DISCONTINUITY_REASON_SEEK:
                return "seek";
            case Player.DISCONTINUITY_REASON_SEEK_ADJUSTMENT:
                return "seek adjustment";
            case Player.DISCONTINUITY_REASON_REMOVE:
                return "removed";
            case Player.DISCONTINUITY_REASON_INTERNAL:
                return "internal";
            default:
                return "reason " + reason;
        }
    }

    private static String playWhenReadyReasonName(final int reason) {
        switch (reason) {
            case Player.PLAY_WHEN_READY_CHANGE_REASON_USER_REQUEST:
                return "request";
            case Player.PLAY_WHEN_READY_CHANGE_REASON_AUDIO_FOCUS_LOSS:
                return "audio focus loss";
            case Player.PLAY_WHEN_READY_CHANGE_REASON_AUDIO_BECOMING_NOISY:
                return "output disconnected";
            default:
                return "reason " + reason;
        }
    }
}
