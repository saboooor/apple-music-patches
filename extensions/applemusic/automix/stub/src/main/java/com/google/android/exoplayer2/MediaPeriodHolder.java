package com.google.android.exoplayer2;

import com.google.android.exoplayer2.source.MediaPeriod;

public class MediaPeriodHolder {
    public MediaPeriodInfo info;
    public MediaPeriod mediaPeriod;
    public boolean prepared;
    public MediaPeriodHolder getNext() { throw new UnsupportedOperationException(); }
    public long getBufferedPositionUs() { throw new UnsupportedOperationException(); }
    public int getRendererIdx() { throw new UnsupportedOperationException(); }
    public long toPeriodTime(long timeUs) { throw new UnsupportedOperationException(); }
}
