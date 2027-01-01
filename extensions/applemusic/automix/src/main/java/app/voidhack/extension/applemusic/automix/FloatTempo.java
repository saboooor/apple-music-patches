package app.voidhack.extension.applemusic.automix;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;

/**
 * Streaming waveform-similarity overlap-add for the small tempo changes used by AutoMix.
 * Both channels use the same splice. We vary the distance between windows, never the
 * sample rate, and keep the original float samples outside each overlap.
 */
final class FloatTempo {
    private static final int FRAME_BYTES = 8;
    private final int rate, hop, pad, search, stride;
    private final int[] comparisons;
    private final float[] samples, fade;
    private final TempoClock clock;
    private ByteBuffer output;
    private int held, continuation;
    private double first, second, fraction;
    private boolean started;

    FloatTempo(int sampleRate, TempoClock clock) {
        this.clock = clock;
        rate = sampleRate;
        hop = rate * 24 / 1000;
        // A 32 ms search span fits a full cycle of deep bass. Retain enough
        // history for the furthest splice plus the tempo change over one hop.
        pad = rate * 20 / 1000;
        search = rate * 16 / 1000;
        stride = Math.max(1, rate / 8000);
        samples = new float[(pad + 2 * hop) * 2];
        fade = new float[rate / 100];
        // Evenly decimating the waveform would miss tones with a period of
        // one or two strides. Vary the sample offset within each interval.
        comparisons = new int[fade.length / stride];
        for (int i = 0; i < comparisons.length; i++) {
            comparisons[i] = 2 * (i * stride + i % stride);
        }
        for (int i = 0; i < fade.length; i++) {
            fade[i] = (float) (0.5 - 0.5 * Math.cos(Math.PI * (i + 1) / fade.length));
        }
    }

    // The two banks carry their own playout durations. A speed update cannot
    // retroactively change already queued samples or introduce block rounding drift.
    ByteBuffer process(ByteBuffer input, float speed) {
        int frames = input.remaining() / FRAME_BYTES;
        reserve(held + frames);
        ByteOrder order = input.order();
        input.order(ByteOrder.nativeOrder());
        while (frames > 0) {
            boolean front = held < hop;
            int count = Math.min(frames, (front ? hop : 2 * hop) - held);
            int pos = (pad + held) * 2;
            for (int i = 0; i < count * 2; i++) {
                float sample = input.getFloat();
                samples[pos++] = Float.isFinite(sample) ? sample : 0;
            }
            if (front) first += count / (double) speed;
            else second += count / (double) speed;
            frames -= count;
            held += count;
            if (held == 2 * hop) {
                emit(hop, first, false);
                System.arraycopy(samples, hop * 2, samples, 0, (pad + hop) * 2);
                held = hop;
                first = second;
                second = 0;
            }
        }
        input.order(order);
        output.flip();
        return output;
    }

    /** Finish at the original last sample. A seek drops this object instead of draining it. */
    ByteBuffer finish() {
        reserve(held);
        if (held > 0) emit(held, first + second, true);
        held = continuation = 0;
        fraction = first = second = 0;
        started = false;
        output.flip();
        return output;
    }

    private void reserve(int frames) {
        // Even the slowest permitted speed (0.92) needs less than 10% extra space.
        int bytes = (frames + frames / 10 + 2) * FRAME_BYTES;
        if (output == null || output.capacity() < bytes) {
            output = ByteBuffer.allocateDirect(Math.max(bytes, hop * 4 * FRAME_BYTES)).order(ByteOrder.nativeOrder());
        }
        output.clear();
    }

    private void emit(int inputCount, double wanted, boolean last) {
        int count = (int) Math.round(fraction + wanted);
        fraction += wanted - count;
        int shift = last ? inputCount - count : started ? match() : 0;
        // Even a short burst should begin and end on its original samples.
        // Limit the final overlap to the history still present on both sides.
        int start = started ? 0 : Math.max(0, -shift);
        int blend = started || last ? Math.min(fade.length, Math.min(held - continuation, count) - start) : 0;
        for (int i = 0; i < count; i++) {
            int frame = i < start ? i : shift + i;
            int pos = 2 * (pad + frame);
            float left = samples[pos], right = samples[pos + 1];
            if (i >= start && i < start + blend) {
                int from = 2 * (pad + continuation + i);
                int step = i - start;
                float weight = fade[blend == fade.length ? step : (step + 1) * fade.length / blend - 1];
                left = samples[from] + weight * (left - samples[from]);
                right = samples[from + 1] + weight * (right - samples[from + 1]);
            }
            output.putFloat(left).putFloat(right);
        }
        clock.advance(inputCount, count, rate);
        continuation = shift + count - inputCount;
        started = true;
    }

    private int match() {
        // Search around the ideal source position, not the last splice. That bounds
        // phase error even when silence or periodic audio gives many equal matches.
        if (continuation == 0) return 0;
        int best = 0;
        double score = cost(0);
        if (Math.abs(continuation) <= search) {
            double natural = cost(continuation);
            if (natural < score) {
                best = continuation;
                score = natural;
            }
        }
        for (int shift = -search; shift <= search; shift += stride) {
            double value = cost(shift);
            if (value < score) {
                best = shift;
                score = value;
            }
        }
        int from = Math.max(-search, best - stride + 1), to = Math.min(search, best + stride - 1);
        for (int shift = from; shift <= to; shift++) {
            double value = cost(shift);
            if (value < score) {
                best = shift;
                score = value;
            }
        }
        return best;
    }

    private double cost(int shift) {
        int a = 2 * (pad + continuation), b = 2 * (pad + shift);
        double error = 0, energy = 0;
        // Compare the two channels independently. A mono sum can cancel a wide stereo signal.
        for (int i : comparisons) {
            double l = samples[a + i], r = samples[a + i + 1];
            double x = samples[b + i], y = samples[b + i + 1];
            error += (l - x) * (l - x) + (r - y) * (r - y);
            energy += l * l + r * r + x * x + y * y;
        }
        return error / (energy + 1e-20) + .015 * shift * shift / (search * search);
    }
}
