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
    private double b0, b1, a1, a2;
    private boolean filtering;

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
            double bass = MixRules.bassIn(t);
            return new Shape(incoming ? bass : 1 - bass, MixRules.centreCut(t, incoming, risk),
                    incoming ? MixRules.incomingHighPass(t) : MixRules.outgoingLowPass(t), incoming, loop);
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
        filtering = false;
    }

    private final class Channel {
        double low, z1, z2;

        void reset() { low = z1 = z2 = 0; }

        float sample(double x) {
            low += lowAlpha * (x - low);
            double value = x - low * (1 - bass);
            if (filtering) {
                double y = b0 * value + z1;
                z1 = b1 * value - a1 * y + z2;
                z2 = b0 * value - a2 * y;
                value = y;
            }
            return (float) Math.max(-1, Math.min(1, value));
        }
    }

    private void coefficients(Shape shape) {
        if (shape.hz <= 0) {
            if (filtering) left.z1 = left.z2 = right.z1 = right.z2 = 0;
            filtering = false;
            return;
        }
        filtering = true;
        double omega = 2 * Math.PI * Math.min(shape.hz, rate * 0.45) / rate;
        double c = Math.cos(omega);
        double alpha = Math.sin(omega) / Math.sqrt(2);
        b0 = (shape.incoming ? 1 + c : 1 - c) / (2 * (1 + alpha));
        b1 = (shape.incoming ? -2 : 2) * b0;
        a1 = -2 * c / (1 + alpha);
        a2 = (1 - alpha) / (1 + alpha);
    }

    void process(ByteBuffer input, ByteBuffer output, int encoding, Shape shape) {
        if (shape == Shape.FLAT || (encoding != PCM_FLOAT && encoding != PCM_16)) {
            reset();
            output.put(input);
            return;
        }
        boolean looping = loop.select(shape.loop);
        coefficients(shape);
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
            float a = left.sample(l - reduction);
            float b = right.sample(r - reduction);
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
