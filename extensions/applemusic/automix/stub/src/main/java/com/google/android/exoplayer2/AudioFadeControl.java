package com.google.android.exoplayer2;

public interface AudioFadeControl {
    enum FadePhase { IDLE, FADE_OUT, FADE_IN, COMPLETED }
    int getCrossFadeState();
    FadePhase getCrossFadePhase();
}
