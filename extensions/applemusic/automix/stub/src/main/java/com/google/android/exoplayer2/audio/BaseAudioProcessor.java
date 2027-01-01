package com.google.android.exoplayer2.audio;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;

/** Compile-only host surface and a small output-buffer lifecycle for unit tests. Never packaged. */
public abstract class BaseAudioProcessor implements AudioProcessor {
    private static final ByteBuffer EMPTY = ByteBuffer.allocateDirect(0);
    protected AudioFormat inputAudioFormat;
    private ByteBuffer storage = EMPTY;
    private ByteBuffer output = EMPTY;
    private boolean ending;
    public abstract AudioFormat onConfigure(AudioFormat format);

    public final ByteBuffer replaceOutputBuffer(int bytes) {
        if (storage.capacity() < bytes) storage = ByteBuffer.allocateDirect(bytes).order(ByteOrder.nativeOrder());
        storage.clear();
        output = storage;
        return output;
    }

    public ByteBuffer getOutput() {
        ByteBuffer result = output;
        output = EMPTY;
        return result;
    }

    public final void startForTest(AudioFormat format) {
        ending = false;
        output = EMPTY;
        inputAudioFormat = format;
        onConfigure(format);
        onFlush();
    }

    public final void endForTest() { ending = true; }
    public boolean isEnded() { return ending && output == EMPTY; }
    protected void onFlush() {}
    protected void onReset() {}
}
