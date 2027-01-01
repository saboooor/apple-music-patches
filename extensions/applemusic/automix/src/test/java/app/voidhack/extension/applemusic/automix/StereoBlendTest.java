package app.voidhack.extension.applemusic.automix;

import ca.saboor.discs.audio.mix.BeatLoop;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.ShortBuffer;
import java.util.Random;
import org.junit.Test;
import static org.junit.Assert.*;

public class StereoBlendTest {
    private static ByteBuffer bytes(int count) {
        return ByteBuffer.allocateDirect(count).order(ByteOrder.nativeOrder());
    }

    @Test public void idleAndUnsupportedBuffersPassThroughExactlyWithOffsets() {
        byte[] source = new byte[4097];
        new Random(128).nextBytes(source);
        StereoBlend dsp = new StereoBlend(44100);
        for (int encoding : new int[]{2, 4, 8}) {
            ByteBuffer in = ByteBuffer.wrap(source).asReadOnlyBuffer();
            in.position(9);
            ByteBuffer expected = in.slice();
            ByteBuffer out = bytes(in.remaining());
            dsp.process(in, out, encoding, encoding == 8 ?
                    StereoBlend.Shape.at(0.5, true, 1) : StereoBlend.Shape.FLAT);
            out.flip();
            assertEquals(expected, out);
            assertFalse(in.hasRemaining());
        }
    }

    @Test public void sonicReadsNativePcmEvenWhenTheRendererLeavesTheDefaultByteOrder() {
        ByteBuffer pcm = bytes(10).putShort((short) 1).putShort((short) 110)
                .putShort((short) -4200).putShort((short) 32767).putShort((short) 2);
        pcm.limit(8).position(2);
        for (ByteOrder order : new ByteOrder[] {ByteOrder.BIG_ENDIAN, ByteOrder.LITTLE_ENDIAN}) {
            ByteBuffer input = pcm.asReadOnlyBuffer().order(order);
            ShortBuffer samples = BlendProcessor.pcm16View(input);
            assertTrue(samples.isReadOnly());
            assertEquals(3, samples.remaining());
            assertEquals(110, samples.get());
            assertEquals(-4200, samples.get());
            assertEquals(32767, samples.get());
            assertEquals(2, input.position());
            assertEquals(8, input.limit());
            assertSame(order, input.order());
            input.position(input.limit());
            assertFalse(BlendProcessor.pcm16View(input).hasRemaining());
        }
    }

    @Test public void sweepsGentlyCutTheCorrectBandOnEachDeck() {
        double bass = sweepRatio(60, .10, true);
        double treble = sweepRatio(9500, .95, false);
        assertTrue(bass >= .53 && bass <= .72);
        assertTrue(treble >= .53 && treble <= .72);
        assertTrue(sweepRatio(4000, .10, true) > .88);
        assertTrue(sweepRatio(500, .95, false) > .88);
        assertEquals(0.35, rms(1000, 0.99, true, 0, false), 0.008);
    }

    private static double sweepRatio(double frequency, double t, boolean incoming) {
        return rms(frequency, t, incoming, 0, false) / rms(frequency, t, incoming, 0, false, false);
    }

    @Test public void sweepEdgesAndDisablingMidMixDoNotStepTheSignal() {
        for (int rate : new int[] {44100, 48000, 96000, 192000}) {
            checkEdge(rate, false, 1000, .400, .401, true);
            checkEdge(rate, true, 80, .599, .600, true);
            checkEdge(rate, false, 9500, .90, .90, false);
            checkEdge(rate, true, 80, .10, .10, false);
        }
    }

    private static void checkEdge(int rate, boolean incoming, int hz, double from, double to, boolean sweep) {
        StereoBlend reference = new StereoBlend(rate), changed = new StereoBlend(rate);
        StereoBlend.Shape before = StereoBlend.Shape.at(from, incoming, 0);
        ByteBuffer warmup = bytes(8 * (rate / 4));
        for (int i = -rate / 4; i < 0; i++) {
            float x = (float) (.72 * Math.cos(2 * Math.PI * hz * i / rate));
            warmup.putFloat(x).putFloat(-x);
        }
        warmup.flip();
        ByteBuffer out = bytes(warmup.remaining());
        reference.process(warmup.duplicate(), out, 4, before);
        out.clear();
        changed.process(warmup, out, 4, before);
        ByteBuffer next = bytes(8).putFloat(.72f).putFloat(-.72f);
        next.flip();
        ByteBuffer a = bytes(8), b = bytes(8);
        reference.process(next.duplicate(), a, 4, before);
        changed.process(next, b, 4, StereoBlend.Shape.at(to, incoming, 0, null, sweep));
        // Even a manual change from maximum depth must ramp over 20 ms.
        double tolerance = sweep ? .0001 : .45 / (.020 * rate);
        assertEquals(a.getFloat(0), b.getFloat(0), tolerance);
        assertEquals(a.getFloat(4), b.getFloat(4), tolerance);
    }

    @Test public void centreAttenuationLeavesAnOppositePhaseSignalIntact() {
        assertTrue(rms(900, 0.72, false, 1, false) < rms(900, 0.72, false, 0, false) * 0.8);
        assertEquals(rms(900, 0.72, false, 1, true), rms(900, 0.72, false, 0, true), 0.000001);
    }

    @Test public void resetDiscardsOldFilterHistoryAndClipsOnlyAtTheOutput() {
        StereoBlend dsp = new StereoBlend(48000);
        ByteBuffer signal = bytes(16000);
        while (signal.hasRemaining()) signal.putFloat(4f).putFloat(-4f);
        signal.flip();
        ByteBuffer out = bytes(signal.remaining());
        dsp.process(signal.asReadOnlyBuffer(), out, 4, StereoBlend.Shape.at(0.2, true, 1));
        out.flip();
        while (out.hasRemaining()) assertTrue(Math.abs(out.getFloat()) <= 1.0f);
        dsp.reset();
        ByteBuffer silence = bytes(8000);
        out.clear();
        dsp.process(silence, out, 4, StereoBlend.Shape.at(0.2, true, 1));
        out.flip();
        while (out.hasRemaining()) assertEquals(0.0f, out.getFloat(), 0f);
    }

    @Test public void bassHandoffIsContinuous() {
        double previous = 0;
        for (int i = 0; i <= 1000; i++) {
            double t = i / 1000.0;
            StereoBlend.Shape a = StereoBlend.Shape.at(t, false, 1);
            StereoBlend.Shape b = StereoBlend.Shape.at(t, true, 1);
            assertEquals(1, a.filter.bass + b.filter.bass, 1e-9);
            assertTrue(b.filter.bass >= previous && b.filter.bass - previous <= 0.0051);
            previous = b.filter.bass;
            assertTrue(a.filter.cut >= 0 && a.filter.cut <= 0.5 && b.filter.cut >= 0 && b.filter.cut <= 0.5);
        }
        assertEquals(1, previous, 0);
    }

    private static double rms(double frequency, double t, boolean incoming, double risk, boolean side) {
        return rms(frequency, t, incoming, risk, side, true);
    }

    private static double rms(double frequency, double t, boolean incoming, double risk, boolean side, boolean sweep) {
        ByteBuffer input = bytes(12000 * 8);
        for (int i = 0; i < 12000; i++) {
            float x = (float) (0.5 * Math.sin(2 * Math.PI * i * frequency / 48000));
            input.putFloat(x).putFloat(side ? -x : x);
        }
        input.flip();
        ByteBuffer out = bytes(input.remaining());
        new StereoBlend(48000).process(input.asReadOnlyBuffer(), out, 4, StereoBlend.Shape.at(t, incoming, risk, null, sweep));
        double power = 0;
        for (int i = 6000; i < 12000; i++) {
            float sample = out.getFloat(i * 8);
            power += sample * sample;
        }
        return Math.sqrt(power / 6000);
    }

    @Test public void onlyTheOutgoingDeckLoopsAndResetDiscardsThePhrase() {
        for (int encoding : new int[] { 2, 4 }) {
            StereoBlend dsp = new StereoBlend(48000);
            BeatLoop.Cue cue = BeatLoop.plan(500, 8, 1, 0, 1);
            assertNull(StereoBlend.Shape.at(.6, true, 0, cue).loop);
            for (int packet = 0; packet < 105; packet++) {
                float value = packet < 25 ? .375f : .0625f;
                ByteBuffer in = ByteBuffer.allocateDirect(960 * 2 * encoding).order(java.nio.ByteOrder.nativeOrder());
                for (int i = 0; i < 960; i++) {
                    if (encoding == 2) in.putShort((short) (value * 32768)).putShort((short) (-value * 16384));
                    else in.putFloat(value).putFloat(-value / 2);
                }
                in.flip();
                ByteBuffer out = ByteBuffer.allocateDirect(in.remaining()).order(java.nio.ByteOrder.nativeOrder());
                StereoBlend.Shape shape = StereoBlend.Shape.at(.15, false, 0, cue);
                dsp.process(in.asReadOnlyBuffer(), out, encoding, shape);
                assertEquals(in.remaining(), out.position());
                double x = Math.max(0, Math.min(1, ((packet - 75) * 960 + 600) / 23999.0));
                float expected = (float) (.375 - .3125 * x * x * (3 - 2 * x));
                int i = 600 * encoding * 2;
                assertEquals(expected, encoding == 2 ? out.getShort(i) / 32768f : out.getFloat(i), .00002);
                assertEquals(-expected / 2, encoding == 2 ?
                        out.getShort(i + 2) / 32768f : out.getFloat(i + 4), .00002);
            }
            dsp.reset();
        }
    }
}
