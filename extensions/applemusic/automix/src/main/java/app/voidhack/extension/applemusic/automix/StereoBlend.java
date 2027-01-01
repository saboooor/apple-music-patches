package app.voidhack.extension.applemusic.automix;

import ca.saboor.discs.audio.mix.CentreBand;
import ca.saboor.discs.audio.mix.BeatLoop;
import ca.saboor.discs.audio.mix.MixRules;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;

/** Per-stream DSP. No frame or sample allocation, and no writes to decoder-owned buffers. */
final class StereoBlend {
    static final int PCM_16 = 2;
    static final int PCM_FLOAT = 4;
    final int rate;
    private final double lowAlpha, smoothing;
    private final CentreBand centre;
    private final BeatLoop loop;
    private final Channel left = new Channel(), right = new Channel();
    private double bass = 1;
    private double sweepAlpha = 1, sweepDepth;

    static final class Shape {
        static final Shape FLAT = new Shape(1, 0, 0, false, null);
        final double bass, cut, hz;
        final boolean incoming;
        final BeatLoop.Cue loop;

        private Shape(double bass, double cut, double hz, boolean incoming, BeatLoop.Cue loop) {
            this.bass = bass;
            this.cut = cut;
            this.hz = hz;
            this.incoming = incoming;
            this.loop = incoming ? null : loop;
        }

        static Shape at(double t, boolean incoming, double risk) {
            return at(t, incoming, risk, null);
        }

        static Shape at(double t, boolean incoming, double risk, BeatLoop.Cue loop) {
            return at(t, incoming, risk, loop, true);
        }

        static Shape at(double t, boolean incoming, double risk, BeatLoop.Cue loop, boolean sweep) {
            double bass = MixRules.bassIn(t);
            double hz = incoming ? MixRules.incomingHighPass(t) : MixRules.outgoingLowPass(t);
            return new Shape(incoming ? bass : 1 - bass, MixRules.centreCut(t, incoming, risk),
                    sweep ? hz : 0, incoming, loop);
        }
    }

    StereoBlend(int sampleRate) {
        rate = sampleRate;
        lowAlpha = 1 - Math.exp(-2 * Math.PI * 180 / rate);
        smoothing = 1 - Math.exp(-1.0 / (rate * 0.02));
        centre = new CentreBand(rate);
        loop = new BeatLoop(rate);
    }

    void reset() {
        bass = 1;
        centre.reset();
        loop.select(null);
        left.reset();
        right.reset();
        sweepAlpha = 1;
        sweepDepth = 0;
    }

    private final class Channel {
        double low, sweepLow;

        void reset() { low = sweepLow = 0; }

        float sample(double x, boolean incoming) {
            low += lowAlpha * (x - low);
            double value = x - low * (1 - bass);
            // One non-resonant pole gives complementary low and high bands.
            // Keep its history warm through bypass, including a mid-mix toggle.
            sweepLow += sweepAlpha * (value - sweepLow);
            value -= sweepDepth * (incoming ? sweepLow : value - sweepLow);
            return (float) Math.max(-1, Math.min(1, value));
        }
    }

    void process(ByteBuffer input, ByteBuffer output, int encoding, Shape shape) {
        if (shape == Shape.FLAT || (encoding != PCM_FLOAT && encoding != PCM_16)) {
            reset();
            output.put(input);
            return;
        }
        boolean looping = loop.select(shape.loop);
        // Fade the sweep in on the deck giving up the bass. Keep at least
        // 55% of its signal dry and move both parameters smoothly per sample.
        double targetDepth = shape.hz > 0 ? 0.45 * (1 - shape.bass) : 0;
        double targetAlpha = shape.hz > 0
                ? 1 - Math.exp(-2 * Math.PI * Math.min(shape.hz, rate * 0.45) / rate) : sweepAlpha;
        boolean floating = encoding == PCM_FLOAT;
        int bytesPerFrame = floating ? 8 : 4;
        ByteOrder original = input.order();
        input.order(ByteOrder.nativeOrder());
        output.order(ByteOrder.nativeOrder());
        while (input.remaining() >= bytesPerFrame) {
            float l = floating ? input.getFloat() : input.getShort() / 32768f;
            float r = floating ? input.getFloat() : input.getShort() / 32768f;
            if (!Float.isFinite(l)) l = 0;
            if (!Float.isFinite(r)) r = 0;
            if (looping) {
                loop.sample(l, r);
                l = loop.left();
                r = loop.right();
            }
            float reduction = centre.reduction(l, r, shape.cut);
            bass += (shape.bass - bass) * smoothing;
            sweepDepth += (targetDepth - sweepDepth) * smoothing;
            sweepAlpha += (targetAlpha - sweepAlpha) * smoothing;
            float a = left.sample(l - reduction, shape.incoming);
            float b = right.sample(r - reduction, shape.incoming);
            if (floating) output.putFloat(a).putFloat(b);
            else output.putShort(pcm(a)).putShort(pcm(b));
        }
        if (input.hasRemaining()) output.put(input);
        input.order(original);
    }

    private static short pcm(float value) {
        return (short) Math.min(32767, Math.round(value * 32768f));
    }
}
