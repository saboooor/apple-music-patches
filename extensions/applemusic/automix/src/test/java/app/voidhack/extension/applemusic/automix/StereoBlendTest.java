package app.voidhack.extension.applemusic.automix;

import ca.saboor.discs.audio.mix.BeatLoop;
import ca.saboor.discs.audio.mix.MixRules;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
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

    @Test public void sweepsCutTheCorrectBandOnEachDeck() {
        assertTrue(rms(60, 0.10, true, 0, false) < rms(4000, 0.10, true, 0, false) * 0.1);
        assertTrue(rms(9500, 0.95, false, 0, false) < rms(500, 0.95, false, 0, false) * 0.1);
        assertEquals(0.35, rms(1000, 0.99, true, 0, false), 0.008);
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

    @Test public void equalPowerAndBassHandoffAreContinuous() {
        double previous = 0;
        for (int i = 0; i <= 1000; i++) {
            double t = i / 1000.0;
            StereoBlend.Shape a = StereoBlend.Shape.at(t, false, 1);
            StereoBlend.Shape b = StereoBlend.Shape.at(t, true, 1);
            assertEquals(1, a.bass + b.bass, 1e-9);
            assertTrue(b.bass >= previous && b.bass - previous <= 0.0051);
            previous = b.bass;
            assertTrue(a.cut >= 0 && a.cut <= 0.5 && b.cut >= 0 && b.cut <= 0.5);
            double angle = MixRules.fadePosition(t, true) * Math.PI / 2;
            assertEquals(1.0, Math.pow(Math.sin(angle), 2) + Math.pow(Math.cos(angle), 2), 1e-9);
        }
        assertEquals(1, previous, 0);
    }

    private static double rms(double frequency, double t, boolean incoming, double risk, boolean side) {
        ByteBuffer input = bytes(12000 * 8);
        for (int i = 0; i < 12000; i++) {
            float x = (float) (0.5 * Math.sin(2 * Math.PI * i * frequency / 48000));
            input.putFloat(x).putFloat(side ? -x : x);
        }
        input.flip();
        ByteBuffer out = bytes(input.remaining());
        new StereoBlend(48000).process(input.asReadOnlyBuffer(), out, 4, StereoBlend.Shape.at(t, incoming, risk));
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
            for (int packet = 0; packet < 100; packet++) {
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
                float expected = packet < 75 ? .375f : .0625f;
                int i = 600 * encoding * 2;
                assertEquals(expected, encoding == 2 ? out.getShort(i) / 32768f : out.getFloat(i), 0);
                assertEquals(-expected / 2, encoding == 2 ?
                        out.getShort(i + 2) / 32768f : out.getFloat(i + 4), 0);
            }
            dsp.reset();
        }
    }
}
