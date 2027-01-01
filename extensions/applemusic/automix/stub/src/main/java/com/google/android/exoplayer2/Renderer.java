package com.google.android.exoplayer2;

import com.google.android.exoplayer2.util.MediaClock;

public interface Renderer {
    MediaClock getMediaClock();
    void handleMessage(int what, Object value) throws Exception;
    boolean isEnded();
}
