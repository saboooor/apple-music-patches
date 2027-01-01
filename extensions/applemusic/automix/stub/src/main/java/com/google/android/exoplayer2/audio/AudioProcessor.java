package com.google.android.exoplayer2.audio;

import java.nio.ByteBuffer;

public interface AudioProcessor {
    final class AudioFormat {
        public static final AudioFormat NOT_SET = new AudioFormat(-1, -1, -1);
        public final int sampleRate, channelCount, encoding;
        public AudioFormat(int rate, int channels, int encoding) {
            this.sampleRate = rate;
            this.channelCount = channels;
            this.encoding = encoding;
        }
    }
    void queueInput(ByteBuffer buffer);
}
