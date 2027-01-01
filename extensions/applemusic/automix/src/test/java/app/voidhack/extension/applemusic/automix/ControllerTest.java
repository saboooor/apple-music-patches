package app.voidhack.extension.applemusic.automix;

import static org.junit.Assert.*;

import com.apple.android.music.mediaapi.models.AudioAnalysis;
import com.apple.android.music.mediaapi.models.audioanalysis.attributes.Beats;
import com.apple.android.music.playback.model.PlayerMediaItem;
import com.google.android.exoplayer2.AudioFadeControl;
import com.google.android.exoplayer2.AudioFadeControl.FadePhase;
import com.google.android.exoplayer2.MediaPeriodHolder;
import com.google.android.exoplayer2.MediaPeriodInfo;
import com.google.android.exoplayer2.PlaybackParameters;
import com.google.android.exoplayer2.Renderer;
import com.google.android.exoplayer2.util.MediaClock;

import java.util.Arrays;
import org.junit.After;
import org.junit.Test;

/** Exercise the public bytecode hooks, including the handoff from composition to playback. */
public class ControllerTest {
    private static final long START = 172_000_000;
    private static final long OFFSET = 62_000_000;

    private static final class Item implements PlayerMediaItem {
        final String id;
        String album;
        final int number;
        Item(String id, int number) { this.id = id; this.number = number; }
        @Override public String getSubscriptionStoreId() { return id; }
        @Override public long getDuration() { return 180_000; }
        @Override public String getAlbumSubscriptionStoreId() { return album; }
        @Override public int getAlbumDiscNumber() { return 1; }
        @Override public int getAlbumTrackNumber() { return number; }
    }

    private static AudioAnalysis analysis(int bpm, int offset) {
        double step = 60000.0 / bpm;
        return new AudioAnalysis() {
            @Override public Beats getBeats() {
                return new Beats() {
                    private Integer[] grid(double speed) {
                        return Arrays.stream(PlannerTest.grid(180_000, speed, offset)).boxed().toArray(Integer[]::new);
                    }
                    @Override public Integer[] getBeatsInMilliseconds() { return grid(step); }
                    @Override public Integer[] getBarsInMilliseconds() { return grid(step * 4); }
                };
            }
        };
    }

    private static final class Period extends MediaPeriodHolder {
        Period next;
        int index;
        long buffered = 15_000_000, sought = -1, seekError;
        Period(int index) {
            this.index = index;
            this.prepared = true;
            this.info = new MediaPeriodInfo() {
                @Override public MediaPeriodInfo copyWithStartPositionUs(long us) {
                    startPositionUs = us;
                    return this;
                }
            };
            info.durationUs = 180_000_000;
            mediaPeriod = position -> {
                sought = position;
                return position == 0 ? 0 : position + seekError;
            };
        }
        @Override public MediaPeriodHolder getNext() { return next; }
        @Override public long getBufferedPositionUs() { return buffered; }
        @Override public int getRendererIdx() { return index; }
        @Override public long toPeriodTime(long timeUs) { return timeUs - OFFSET; }
    }

    private static final class Output implements Renderer, MediaClock {
        long time;
        float gain = -1;
        int messages;
        boolean ended;
        PlaybackParameters parameters = new PlaybackParameters(1, 0.95f, false);
        final Object audioSink = new Object();
        Output() { BlendProcessor.append(audioSink, new com.google.android.exoplayer2.audio.AudioProcessor[0]); }
        @Override public MediaClock getMediaClock() { return this; }
        @Override public long getPositionUs() { return time; }
        @Override public PlaybackParameters getPlaybackParameters() { return parameters; }
        @Override public void setPlaybackParameters(PlaybackParameters value) { parameters = value; }
        @Override public boolean isEnded() { return ended; }
        @Override public void handleMessage(int what, Object value) {
            assertEquals(2, what);
            gain = (Float) value;
            messages++;
        }
    }

    private static final class Host implements AudioFadeControl {
        private boolean transitionDataAvailable = true;
        private FadePhase fadePhase = FadePhase.IDLE;
        private boolean paused;
        private long secondTrackOffsetUs = Long.MAX_VALUE;
        final Output a = new Output(), b = new Output();
        private final Renderer[] renderers = { a, b };
        final Period out = new Period(0), in = new Period(1);
        final Item previous = new Item("1", 1), next = new Item("2", 2);
        int mode;
        Host() { out.next = in; }
        @Override public int getCrossFadeState() { return mode; }
        @Override public FadePhase getCrossFadePhase() { return fadePhase; }
        private PlayerMediaItem getPlayerMediaItemFromPeriodHolder(MediaPeriodHolder holder) {
            return holder == out ? previous : next;
        }
        void compose() {
            AutoMix.begin(this, previous, next);
            AutoMix.feature(this, analysis(120, 0), 180_000);
            AutoMix.feature(this, analysis(128, 225), 180_000);
        }
        int start(long us) { return AutoMix.start(this, out, in, OFFSET + START + us); }
        boolean tick(long us) {
            a.time = OFFSET + START + us;
            return AutoMix.tick(this, out, in, a.time);
        }
    }

    final Host host = new Host();

    @After public void clear() {
        AutoMix.reset(host);
        Settings.enabled = true;
    }

    @Test public void playbackUsesMediaClockAndRestoresPitchSpeedAndDsp() {
        host.compose();
        host.transitionDataAvailable = false;
        assertFalse(AutoMix.hold(host, host.out, OFFSET + START - 1));
        assertEquals(-1, host.start(0));
        host.transitionDataAvailable = true;
        assertTrue(AutoMix.hold(host, host.out, OFFSET + START - 1));
        assertEquals(0, host.start(-1));
        assertEquals(1, host.start(10_000));
        assertEquals(225_000, host.in.sought);
        assertEquals(225_000, host.in.info.startPositionUs);
        assertEquals(FadePhase.FADE_OUT, host.fadePhase);
        assertTrue(host.tick(10_000));
        assertEquals(.9375, host.b.parameters.speed, .001);
        assertEquals(.95, host.b.parameters.pitch, .001);
        assertTrue(host.tick(500_000));
        int messages = host.b.messages;
        host.tick(500_000);
        host.paused = true;
        host.tick(3_000_000);
        assertEquals(messages, host.b.messages);
        host.paused = false;
        host.tick(4_000_000);
        assertEquals(FadePhase.FADE_IN, host.fadePhase);
        assertEquals(.9375, host.b.parameters.speed / host.a.parameters.speed, .001);
        assertEquals(1, host.a.gain * host.a.gain + host.b.gain * host.b.gain, .00001);
        assertNotSame(StereoBlend.Shape.FLAT, BlendProcessor.forRenderer(host.b).shape);
        host.tick(8_000_000);
        assertEquals(FadePhase.COMPLETED, host.fadePhase);
        assertEquals(0, host.a.gain, 0);
        assertEquals(1, host.b.gain, 0);
        assertEquals(1, host.b.parameters.speed, 0);
        assertEquals(1, host.a.parameters.speed, 0);
        assertSame(StereoBlend.Shape.FLAT, BlendProcessor.forRenderer(host.a).shape);
    }

    @Test public void staleTimedOutOrInaccurateSeeksDoNotStart() {
        host.compose();
        assertEquals(-1, host.start(100_000));
        assertEquals(-1, host.in.sought);
        host.compose();
        host.in.buffered = 900_000;
        assertEquals(-1, host.start(1));
        assertEquals(-1, host.in.sought);
        host.in.buffered = 12_000_000;
        host.in.seekError = 250_000;
        host.compose();
        assertEquals(-1, host.start(1));
        assertEquals(0, host.in.sought);
        assertEquals(FadePhase.IDLE, host.fadePhase);
    }

    @Test public void modeChangesSequentialAlbumsMissingMetadataAndStalePairsUseStock() {
        for (int mode : new int[]{1, 2}) {
            host.mode = mode;
            host.compose();
            assertEquals(-1, host.start(1));
        }
        host.mode = 0;
        host.previous.album = host.next.album = "album";
        host.compose();
        assertEquals(-1, host.start(1));
        host.previous.album = null;
        AutoMix.begin(host, host.previous, host.next);
        AutoMix.feature(host, null, 180_000);
        AutoMix.feature(host, analysis(120, 0), 180_000);
        assertEquals(-1, host.start(1));
        host.compose();
        Settings.enabled = false;
        assertEquals(-1, host.start(1));
        Settings.enabled = true;
        host.in.info.durationUs = 90_000_000;
        assertEquals(-1, host.start(1));
        assertFalse(host.tick(1));
        assertEquals(0, host.b.messages);
    }

    @Test public void repeatedCompositionCallbackKeepsThePublishedPlanUntilReset() {
        host.compose();
        AutoMix.begin(host, host.previous, host.next);
        assertEquals(1, host.start(1));
        AutoMix.reset(host);
        assertFalse(host.tick(1));
    }

    @Test public void slowBufferKeepsAnEarlierStockCrossfadeAvailable() {
        host.secondTrackOffsetUs = START - 3_000_000;
        host.in.buffered = 1_500_000;
        host.compose();
        assertEquals(0, host.start(-3_500_000));
        assertEquals(-1, host.start(-3_050_000));
        assertEquals(-1, host.in.sought);
        assertFalse(AutoMix.hold(host, host.out, START + OFFSET));
    }

    @Test public void floatOutputAvoidsAnUnsupportedTempoChange() {
        BlendProcessor.forRenderer(host.a).encoding = StereoBlend.PCM_FLOAT;
        host.compose();
        assertEquals(-1, host.start(1));
        assertEquals(-1, host.in.sought);
    }

    @Test public void switchingToManualRestoresSpeedAndDsp() {
        host.compose();
        assertEquals(1, host.start(1));
        host.tick(3_200_000);
        AutoMix.mode(host, 1);
        assertEquals(1, host.a.parameters.speed, 0);
        assertEquals(1, host.b.parameters.speed, 0);
        assertSame(StereoBlend.Shape.FLAT, BlendProcessor.forRenderer(host.b).shape);
    }

    @Test public void resetDuringOverlapRestoresBothRenderers() {
        host.compose();
        assertEquals(1, host.start(1));
        host.tick(3_200_000);
        assertNotEquals(1, host.a.parameters.speed, .001);
        AutoMix.reset(host);
        assertEquals(1, host.a.parameters.speed, 0);
        assertEquals(1, host.b.parameters.speed, 0);
        assertSame(StereoBlend.Shape.FLAT, BlendProcessor.forRenderer(host.b).shape);
        assertFalse(host.tick(4_000_000));
    }
}
