package com.google.android.exoplayer2;

public final class PlaybackParameters {
    public final float speed, pitch;
    public final boolean skipSilence;
    public PlaybackParameters(float speed, float pitch, boolean skipSilence) {
        this.speed = speed;
        this.pitch = pitch;
        this.skipSilence = skipSilence;
    }
}
