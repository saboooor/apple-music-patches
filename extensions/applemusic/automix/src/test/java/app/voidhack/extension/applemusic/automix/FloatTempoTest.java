package app.voidhack.extension.applemusic.automix;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.Random;

import org.junit.Test;
import static org.junit.Assert.*;

public class FloatTempoTest {
    private static ByteBuffer signal(int rate, int frames, double hz, float amplitude) {
        ByteBuffer input = ByteBuffer.allocate(frames * 8).order(ByteOrder.nativeOrder());
        for (int frame = 0; frame < frames; frame++) {
            float x = (float) (amplitude * Math.sin(2 * Math.PI * frame * hz / rate));
            input.putFloat(x).putFloat(-x / 2);
        }
        input.flip();
        return input;
    }

    private static ByteBuffer stretch(int rate, ByteBuffer input, float speed, int packet) {
        TempoClock clock = new TempoClock();
        FloatTempo processor = new FloatTempo(rate, clock);
        int bytes = input.remaining();
        ByteBuffer result = ByteBuffer.allocate(bytes * 2).order(ByteOrder.nativeOrder());
        while (input.hasRemaining()) {
            int take = Math.min(packet * 8, input.remaining());
            ByteBuffer part = input.asReadOnlyBuffer();
            part.limit(part.position() + take);
            result.put(processor.process(part, speed));
            assertFalse(part.hasRemaining());
            assertEquals(ByteOrder.BIG_ENDIAN, part.order());
            input.position(input.position() + take);
        }
        result.put(processor.finish());
        assertFalse(processor.finish().hasRemaining());
        result.flip();
        int frames = result.remaining() / 8;
        assertEquals(Math.round((bytes / 8) / (double) speed), frames);
        assertEquals((bytes / 8) * 1_000_000L / rate, clock.mediaTime(frames * 1_000_000L / rate), 1);
        return result;
    }

    @Test public void tempoChangesPreservePitchStereoAndSub16BitSamples() {
        for (int rate : new int[]{44100, 48000, 88200, 96000, 176400, 192000}) {
            for (float speed : new float[]{.92f, .9375f, 1.033f, 1.08f}) {
                // A 24-bit signal quieter than the least significant bit of a 16-bit sample.
                ByteBuffer out = stretch(rate, signal(rate, rate, 440, 1f / 131072), speed, 1024);
                int crossings = 0;
                double power = 0;
                float previous = 0;
                int frames = out.remaining() / 8;
                while (out.hasRemaining()) {
                    float left = out.getFloat(), right = out.getFloat();
                    assertTrue(Float.isFinite(left));
                    assertEquals(-left / 2, right, 1e-12);
                    if (previous <= 0 && left > 0) crossings++;
                    power += left * left;
                    previous = left;
                }
                assertEquals("pitch at " + rate + " / " + speed, 440, (double) crossings * rate / frames, 2);
                assertEquals(1.0, Math.sqrt(power * 2 / frames) * 131072, .025);
            }
        }
    }

    @Test public void deepBassAndTrebleKeepTheirPitchAcrossTheSearchWindow() {
        for (int rate : new int[]{44100, 48000, 192000}) {
            for (int hz : new int[]{33, 50, 4000, 12000, 20000}) {
                for (float speed : new float[]{.92f, 1.033f, 1.08f}) {
                    ByteBuffer out = stretch(rate, signal(rate, 2 * rate, hz, .75f), speed, 4096);
                    int frames = out.remaining() / 8, crossings = 0;
                    double energy = 0;
                    float previous = 0;
                    while (out.hasRemaining()) {
                        float x = out.getFloat();
                        out.getFloat();
                        if (previous <= 0 && x > 0) crossings++;
                        previous = x;
                        energy += x * x;
                    }
                    String label = hz + " Hz at " + rate + " / " + speed;
                    assertEquals(label, hz, crossings * (double) rate / frames, .6);
                    assertEquals(label, .75, Math.sqrt(energy * 2 / frames), .005);
                }
            }
        }
    }

    @Test public void shortBurstsJoinBothSidesWithoutLosingTheEndpoints() {
        for (int rate : new int[]{8000, 44100, 48000, 192000}) {
            for (float speed : new float[]{.92f, 1.08f}) {
                for (int frames : new int[]{rate / 80, rate / 28, rate, rate * 2}) {
                    ByteBuffer source = signal(rate, frames, 250.25, .75f);
                    float first = source.getFloat(0), last = source.getFloat(source.limit() - 8);
                    ByteBuffer result = stretch(rate, source, speed, 173);
                    assertEquals(first, result.getFloat(0), .001);
                    assertEquals(last, result.getFloat(result.limit() - 8), 1e-6);
                }
            }
        }
    }

    @Test public void gaplessSwitchDoesNotUndoTheLastQueuedTempoChange() {
        for (int input : new int[]{45000, 51000}) {
            TempoClock clock = new TempoClock();
            clock.advance(input, 48000, 48000);
            long before = clock.mediaTime(980_000);
            clock.checkpoint(1_000_000);
            assertEquals(before, clock.mediaTime(980_000), 1);
            assertEquals(input * 1_000_000L / 48000, clock.mediaTime(999_999), 2);
            assertEquals(1_000_000, clock.mediaTime(1_000_000));
            clock.advance(44100, 44100, 44100);
            assertEquals(1_930_000, clock.mediaTime(1_930_000));
        }
    }

    @Test public void packetSplitsAndPartialLastWindowsPreserveTheSameSamples() {
        for (int frames : new int[]{1, 13, 801, 2303, 2304, 2305, 48481}) {
            for (float speed : new float[]{.92f, 1.08f}) {
                ByteBuffer a = signal(48000, frames, 330, .75f);
                ByteBuffer b = a.duplicate();
                assertEquals(stretch(48000, a, speed, 13), stretch(48000, b, speed, frames));
            }
        }
    }

    @Test public void rampAcrossArbitraryChunksKeepsFractionalFramesAndNeverRunsBackward() {
        TempoClock clock = new TempoClock();
        int rate = 96000;
        FloatTempo processor = new FloatTempo(rate, clock);
        int in = 0, out = 0;
        double wanted = 0;
        Random random = new Random(27);
        ByteBuffer source = signal(rate, 4096, 930, .5f);
        for (int n = 0; n < 320; n++) {
            int count = 1 + random.nextInt(4096);
            float speed = .92f + .16f * n / 319;
            in += count;
            wanted += count / (double) speed;
            source.position(0);
            source.limit(count * 8);
            out += processor.process(source, speed).remaining() / 8;
            assertTrue(out <= wanted + 1);
            assertTrue(wanted - out < rate * .055);
        }
        out += processor.finish().remaining() / 8;
        assertEquals(Math.round(wanted), out);
        long previous = -1;
        for (long us = 0; us <= out * 1_000_000L / rate; us += 500) {
            long mapped = clock.mediaTime(us);
            assertTrue(mapped > previous);
            previous = mapped;
        }
        assertEquals(in * 1_000_000L / rate, clock.mediaTime(out * 1_000_000L / rate), 1);
    }

    @Test public void onlyPlayedFramesMoveTheClockAndGaplessChangesKeepQueuedHistory() {
        TempoClock clock = new TempoClock();
        clock.advance(48000, 48000, 48000);
        clock.advance(45000, 48000, 48000);
        clock.advance(48000, 48000, 48000);
        assertEquals(770_000, clock.mediaTime(770_000));
        assertEquals(1_468_750, clock.mediaTime(1_500_000));
        assertEquals(2_937_500, clock.mediaTime(3_000_000));
        clock.checkpoint(3_000_000);
        clock.advance(103000, 100000, 100000);
        assertEquals(1_468_750, clock.mediaTime(1_500_000));
        assertEquals(2_837_500, clock.mediaTime(2_900_000));
        assertEquals(3_000_000, clock.mediaTime(3_000_000));
        assertEquals(3_515_000, clock.mediaTime(3_500_000));
        clock.checkpoint(0);
        assertEquals(3_500_000, clock.mediaTime(3_500_000));
    }

    @Test public void longQueuesKeepTheLatestOffsetAcrossManyTransitions() {
        TempoClock clock = new TempoClock();
        for (int i = 0; i < 2500; i++) {
            clock.advance(980, 1000, 48000);
            clock.advance(480, 480, 48000);
        }
        assertEquals(2500L * 1460 * 1_000_000 / 48000,
                clock.mediaTime(2500L * 1480 * 1_000_000 / 48000), 1);
    }
}
