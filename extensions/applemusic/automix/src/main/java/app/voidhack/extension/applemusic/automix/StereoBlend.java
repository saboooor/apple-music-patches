package app.voidhack.extension.applemusic.automix;

import ca.saboor.discs.audio.mix.BeatLoop;
import ca.saboor.discs.audio.mix.MixFilter;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;

/** Adapt native-order PCM to the shared mixer without writing to decoder-owned memory. */
final class StereoBlend {
    static final int PCM_16 = 2;
    static final int PCM_FLOAT = 4;
    final int rate;
    private final MixFilter filter;
    private final BeatLoop loop;

    static final class Shape {
        static final Shape FLAT = new Shape(MixFilter.Shape.FLAT, null);
        final MixFilter.Shape filter;
        final BeatLoop.Cue loop;

        private Shape(MixFilter.Shape filter, BeatLoop.Cue loop) {
            this.filter = filter;
            this.loop = filter.incoming ? null : loop;
        }

        Shape withStems(double amount) {
            return this == FLAT || !(amount > 0) ? this : new Shape(filter.withStems(amount), loop);
        }

        static Shape at(double t, boolean incoming, double risk) {
            return at(t, incoming, risk, null);
        }

        static Shape at(double t, boolean incoming, double risk, BeatLoop.Cue loop) {
            return at(t, incoming, risk, loop, true);
        }

        static Shape at(double t, boolean incoming, double risk, BeatLoop.Cue loop, boolean sweep) {
            return at(t, incoming, risk, loop, sweep, 0);
        }

        static Shape at(double t, boolean incoming, double risk, BeatLoop.Cue loop, boolean sweep, int beats) {
            return new Shape(MixFilter.Shape.at(t, incoming, risk, sweep, beats), loop);
        }
    }

    StereoBlend(int sampleRate) {
        rate = sampleRate;
        filter = new MixFilter(rate);
        loop = new BeatLoop(rate);
    }

    void reset() {
        filter.reset();
        loop.select(null);
    }

    void process(ByteBuffer input, ByteBuffer output, int encoding, Shape shape) {
        process(input, output, encoding, encoding, shape);
    }

    void process(ByteBuffer input, ByteBuffer output, int encoding, int target, Shape shape) {
        if (shape == Shape.FLAT || (encoding != PCM_FLOAT && encoding != PCM_16)) {
            reset();
            output.put(input);
            return;
        }
        boolean looping = loop.select(shape.loop);
        filter.prepare(shape.filter);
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
            filter.sample(l, r);
            float a = filter.left(), b = filter.right();
            if (target == PCM_FLOAT) output.putFloat(a).putFloat(b);
            else output.putShort(pcm(a)).putShort(pcm(b));
        }
        if (input.hasRemaining()) output.put(input);
        input.order(original);
    }

    static short pcm(float value) {
        return (short) Math.max(-32768, Math.min(32767, Math.round(value * 32768f)));
    }
}
