package com.google.android.exoplayer2.audio;

import java.nio.ByteBuffer;

/** Compile-time surface of the player's PCM processor. Never packaged with the extension. */
public abstract class BaseAudioProcessor implements AudioProcessor {
    protected AudioFormat inputAudioFormat;
    public abstract AudioFormat onConfigure(AudioFormat format);
    public final ByteBuffer replaceOutputBuffer(int bytes) { throw new UnsupportedOperationException(); }
    public ByteBuffer getOutput() { throw new UnsupportedOperationException(); }
    public boolean isEnded() { throw new UnsupportedOperationException(); }
    protected void onFlush() {}
    protected void onReset() {}
}
