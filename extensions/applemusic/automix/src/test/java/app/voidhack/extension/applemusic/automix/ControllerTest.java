package app.voidhack.extension.applemusic.automix;

import static org.junit.Assert.*;

import app.voidhack.extension.applemusic.automix.MixStatus.Stage;

import ca.saboor.discs.audio.mix.MixRules;
import ca.saboor.discs.audio.mix.StemMix;
import com.google.android.exoplayer2.audio.AudioProcessor;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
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
    private static final long START = 156_000_000;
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
        long buffered = 35_000_000, sought = -1, seekError;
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
        final BlendProcessor processor = (BlendProcessor) BlendProcessor.append(audioSink, new AudioProcessor[0])[0];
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
        Settings.verbose = false;
        Settings.sweep = true;
        Settings.beatLoops = true;
        Settings.separation = null;
        Settings.stemMode = StemMix.Mode.OFF;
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
        host.tick(12_000_000);
        assertEquals(FadePhase.FADE_IN, host.fadePhase);
        assertEquals(.9375, host.b.parameters.speed / host.a.parameters.speed, .001);
        assertEquals(.5, host.a.gain, .00001);
        assertEquals(.5, host.b.gain, .00001);
        assertNotSame(StereoBlend.Shape.FLAT, BlendProcessor.forRenderer(host.b).shape);
        host.tick(24_000_000);
        assertEquals(FadePhase.COMPLETED, host.fadePhase);
        assertEquals(0, host.a.gain, 0);
        assertEquals(1, host.b.gain, 0);
        assertEquals(1, host.b.parameters.speed, 0);
        assertEquals(1, host.a.parameters.speed, 0);
        assertSame(StereoBlend.Shape.FLAT, BlendProcessor.forRenderer(host.a).shape);
    }

    @Test public void staleTimedOutOrInaccurateSeeksDoNotStart() {
        host.compose();
        assertEquals(-1, host.start(20_100_000));
        assertEquals(Stage.LATE, MixStatus.current().stage());
        assertEquals(-1, host.in.sought);
        host.compose();
        host.in.buffered = 900_000;
        host.secondTrackOffsetUs = START;
        assertEquals(-1, host.start(1));
        assertEquals(-1, host.in.sought);
        assertEquals(Stage.BUFFER, MixStatus.current().stage());
        host.in.buffered = 35_000_000;
        host.in.seekError = 250_000;
        host.compose();
        assertEquals(-1, host.start(1));
        assertEquals(0, host.in.sought);
        assertEquals(Stage.SEEK, MixStatus.current().stage());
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

    @Test public void latePreloadCanCatchTheNextWindowBeforeAppleWouldHaveStarted() {
        host.secondTrackOffsetUs = START + 17_000_000;
        host.compose();
        host.in.buffered = 900_000;
        assertEquals(0, host.start(0));
        assertEquals(-1, host.in.sought);
        assertEquals(16_000, MixStatus.current().details.durationMs);
        host.in.buffered = 18_000_000;
        assertEquals(0, host.start(7_900_000));
        assertEquals(1, host.start(8_000_000));
        assertEquals(225_000, host.in.sought);
    }

    @Test public void unavailableShorterWindowDoesNotStealTheStockStartDeadline() {
        host.secondTrackOffsetUs = START + 5_000_000;
        host.compose();
        host.in.buffered = 1_000_000;
        assertEquals(0, host.start(0));
        assertEquals(0, host.start(4_800_000));
        assertEquals(-1, host.start(4_910_000));
        assertEquals(Stage.BUFFER, MixStatus.current().stage());
        assertEquals(-1, host.in.sought);
    }

    @Test public void longBlendKeepsEachBasslineUnderTheOtherDeckBeforeAndAfterTheSwap() {
        BlendProcessor.Bus a = BlendProcessor.forRenderer(host.a), b = BlendProcessor.forRenderer(host.b);
        host.compose();
        assertEquals(1, host.start(0));
        assertTrue(host.tick(9_600_000));
        assertEquals(1.0, a.shape.filter.bass, 0);
        assertEquals(0.0, b.shape.filter.bass, 0);
        assertTrue(host.tick(14_400_000));
        assertEquals(0.0, a.shape.filter.bass, 0);
        assertEquals(1.0, b.shape.filter.bass, 0);
    }

    @Test public void bufferShortageMovesToALaterBarWithoutSeekingOrReplayingTheIntro() {
        host.compose();
        host.in.buffered = 15_000_000;
        assertEquals(0, host.start(0));
        assertEquals(-1, host.in.sought);
        assertEquals(12_000, MixStatus.current().details.durationMs);
        assertEquals(168_000, MixStatus.current().details.startMs);
        assertEquals(0, host.start(11_900_000));
        assertEquals(1, host.start(12_000_000));
        assertEquals(225_000, host.in.sought);
        assertTrue(host.tick(18_000_000));
        assertEquals(50, MixStatus.current().percent);
        assertTrue(host.tick(24_000_000));
        assertEquals(FadePhase.COMPLETED, host.fadePhase);
    }

    @Test public void latePreparationUsesAnAlignedShorterWindowAndItsOwnLoop() {
        host.compose();
        assertTrue(AutoMix.hold(host, host.out, START + OFFSET + 15_000_000));
        assertEquals(0, host.start(15_000_000));
        assertEquals(8_000, MixStatus.current().details.durationMs);
        assertEquals(2, MixStatus.current().details.loopBeats);
        assertEquals(1, host.start(16_010_000));
        assertEquals(225_000, host.in.sought);
    }

    @Test public void alignedFullScalePeaksStayInRangeAndTheFadeKeepsTheSameBalance() {
        host.compose();
        assertEquals(1, host.start(0));
        for (int ms = 0; ms <= 24000; ms += 20) {
            assertTrue(host.tick(ms * 1000L));
            float a = host.a.gain, b = host.b.gain;
            assertTrue(a >= 0 && b >= 0 && a + b <= 1.000001);
            double angle = MixRules.fadePosition(ms / 24000.0, true) * Math.PI / 2;
            assertEquals(angle, Math.atan2(b, a), .00001);
        }
    }

    @Test public void sweepCanBeDisabledDuringAMixWithoutLosingBassLoopOrTempo() {
        host.compose();
        assertEquals(1, host.start(0));
        BlendProcessor.Bus a = BlendProcessor.forRenderer(host.a), b = BlendProcessor.forRenderer(host.b);
        host.tick(0);
        host.tick(10_100_000);
        host.tick(12_000_000);
        assertTrue(a.shape.filter.hz > 0 && b.shape.filter.hz > 0);
        assertNotNull(a.shape.loop);
        Settings.sweep = false;
        host.tick(12_020_000);
        assertEquals(0, a.shape.filter.hz, 0);
        assertEquals(0, b.shape.filter.hz, 0);
        assertNotNull(a.shape.loop);
        assertTrue(a.shape.filter.bass < .5 && b.shape.filter.bass > .5);
        assertEquals(.9375, b.speed / a.speed, .001);
        Settings.sweep = true;
        host.tick(12_040_000);
        assertTrue(a.shape.filter.hz > 0 && b.shape.filter.hz > 0);
    }

    @Test public void floatOutputUsesThePcmProcessorWithoutDoubleStretchingEitherDeck() {
        for (int formatA : new int[]{StereoBlend.PCM_16, StereoBlend.PCM_FLOAT}) {
            for (int formatB : new int[]{StereoBlend.PCM_16, StereoBlend.PCM_FLOAT}) {
                Host pair = new Host();
                BlendProcessor.Bus a = BlendProcessor.forRenderer(pair.a), b = BlendProcessor.forRenderer(pair.b);
                a.encoding = formatA;
                b.encoding = formatB;
                pair.compose();
                assertEquals(1, pair.start(1));
                assertTrue(pair.tick(0));
                assertEquals(.9375, b.speed, .001);
                assertTrue(pair.tick(10_100_000));
                assertTrue(MixStatus.current().details.ramp);
                assertEquals(formatA == StereoBlend.PCM_FLOAT || formatB == StereoBlend.PCM_FLOAT,
                        MixStatus.current().floatTempo);
                assertEquals(.9375, b.speed / a.speed, .001);
                assertEquals(formatA == StereoBlend.PCM_FLOAT ? 1 : a.speed, pair.a.parameters.speed, 0);
                assertEquals(formatB == StereoBlend.PCM_FLOAT ? 1 : b.speed, pair.b.parameters.speed, 0);
                assertNotNull(a.shape.loop);
                assertNull(b.shape.loop);
                assertTrue(pair.tick(24_000_000));
                assertEquals(1, a.speed, 0);
                assertEquals(1, b.speed, 0);
                assertEquals(1, pair.a.parameters.speed, 0);
                assertEquals(1, pair.b.parameters.speed, 0);
                AutoMix.reset(pair);
            }
        }
    }

    @Test public void incomingFormatCanArriveAfterTheCue() {
        BlendProcessor.Bus b = BlendProcessor.forRenderer(host.b);
        host.compose();
        assertEquals(1, host.start(1));
        assertTrue(host.tick(0));
        assertFalse(MixStatus.current().floatTempo);
        assertEquals(.9375, b.speed, .001);
        // When the float sink is initialized, it resets its native parameters to 1x.
        b.encoding = StereoBlend.PCM_FLOAT;
        host.b.parameters = new PlaybackParameters(1, 1, false);
        assertTrue(host.tick(40_000));
        assertTrue(MixStatus.current().floatTempo);
        assertEquals(.9375, b.speed, .001);
        assertTrue(host.tick(10_100_000));
        assertEquals(1, host.b.parameters.speed, 0);
        assertEquals(.9375, b.speed / host.a.parameters.speed, .001);
        AutoMix.reset(host);
        assertEquals(1, b.speed, 0);
    }

    @Test public void unsupportedLayoutAndExistingSpeedStillFallBackBeforeSeeking() {
        BlendProcessor.Bus a = BlendProcessor.forRenderer(host.a);
        a.encoding = -1;
        host.compose();
        assertEquals(-1, host.start(1));
        assertEquals(Stage.OUTPUT, MixStatus.current().stage());
        assertEquals(-1, host.in.sought);
        a.encoding = StereoBlend.PCM_FLOAT;
        host.a.parameters = new PlaybackParameters(1.25f, 1, false);
        host.compose();
        assertEquals(-1, host.start(1));
        assertEquals(Stage.SPEED, MixStatus.current().stage());
        assertEquals(-1, host.in.sought);
        assertEquals(1.25f, host.a.parameters.speed, 0);
        host.a.parameters = null;
        host.compose();
        assertEquals(-1, host.start(1));
        assertEquals(Stage.CLOCK, MixStatus.current().stage());
    }

    @Test public void interruptingAFloatMixClearsBothSpeedsAndTheLoop() {
        BlendProcessor.Bus a = BlendProcessor.forRenderer(host.a), b = BlendProcessor.forRenderer(host.b);
        a.encoding = b.encoding = StereoBlend.PCM_FLOAT;
        host.compose();
        assertEquals(1, host.start(1));
        host.tick(10_100_000);
        assertNotNull(a.shape.loop);
        assertNotEquals(1, a.speed, .001);
        AutoMix.mode(host, 1);
        assertEquals(1, a.speed, 0);
        assertEquals(1, b.speed, 0);
        assertSame(StereoBlend.Shape.FLAT, a.shape);
        assertSame(StereoBlend.Shape.FLAT, b.shape);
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
        assertFalse(host.tick(12_000_000));
    }

    @Test public void verboseReportFollowsTheLivePairAndMediaClock() {
        Settings.verbose = true;
        AutoMix.begin(host, host.previous, host.next);
        MixStatus report = MixStatus.current();
        assertEquals(Stage.ANALYZING, report.stage());
        AutoMix.feature(host, analysis(120, 0), 180_000);
        AutoMix.feature(host, analysis(128, 225), 180_000);
        assertEquals(Stage.PREPARING, report.stage());
        assertEquals(0, host.start(-1));
        assertEquals(Stage.READY, report.stage());
        assertEquals(156_000, report.details.startMs);
        assertEquals(24_000, report.details.durationMs);
        assertEquals(225, report.details.cueMs);
        assertEquals(4, report.details.loopBeats);
        assertTrue(report.details.ramp);
        assertEquals(1, host.start(1));
        assertEquals(Stage.STARTING, report.stage());
        assertTrue(host.tick(6_000_000));
        assertEquals(Stage.MIXING, report.stage());
        assertEquals(25, report.percent);
        host.paused = true;
        assertTrue(host.tick(12_000_000));
        assertEquals(Stage.PAUSED, report.stage());
        assertEquals(25, report.percent);
        host.paused = false;
        assertTrue(host.tick(18_000_000));
        assertEquals(75, report.percent);
        assertTrue(host.tick(24_000_000));
        assertEquals(Stage.FINISHED, report.stage());
        assertEquals(100, report.percent);
        AutoMix.reset(host);
        assertEquals(Stage.WAITING, MixStatus.current().stage());
        assertNull(MixStatus.current().details);
    }

    @Test public void analysisFailureDoesNotInventATempoMismatch() {
        AutoMix.begin(host, host.previous, host.next);
        AutoMix.feature(host, null, 180_000);
        AutoMix.feature(host, analysis(128, 0), 180_000);
        assertEquals(Stage.METADATA, MixStatus.current().stage());
        AutoMix.begin(host, host.previous, host.next);
        AutoMix.feature(host, analysis(120, 0), 180_000);
        AutoMix.feature(host, analysis(140, 0), 180_000);
        assertEquals(Stage.TEMPO, MixStatus.current().stage());
        assertEquals(-1, host.start(1));
    }

    @Test public void repeatAlbumManualAndNoNextAreDistinct() {
        Settings.verbose = true;
        AutoMix.begin(host, host.previous, null);
        assertEquals(Stage.NO_NEXT, MixStatus.current().stage());
        AutoMix.begin(host, host.previous, host.previous);
        assertEquals(Stage.SAME_SONG, MixStatus.current().stage());
        host.previous.album = host.next.album = "album";
        AutoMix.begin(host, host.previous, host.next);
        assertEquals(Stage.ALBUM, MixStatus.current().stage());
        AutoMix.mode(host, 1);
        assertEquals(Stage.AUTOMATIC, MixStatus.current().stage());
        AutoMix.mode(host, 0);
        AutoMix.eligibility(host, false);
        assertEquals(Stage.INELIGIBLE, MixStatus.current().stage());
        AutoMix.eligibility(host, true);
        assertEquals(Stage.WAITING, MixStatus.current().stage());
    }

    @Test public void lateCallbacksAndUnrelatedResetsCannotReplaceTheNewPair() {
        Host other = new Host();
        AutoMix.begin(other, other.previous, other.next);
        host.compose();
        assertEquals(0, host.start(-1));
        AutoMix.feature(other, null, 180_000);
        AutoMix.reset(other);
        assertEquals(Stage.READY, MixStatus.current().stage());
        assertEquals(225, MixStatus.current().details.cueMs);
    }

    @Test public void turningLoopsOffBeforeTheMixChangesTheLiveReport() {
        host.compose();
        assertEquals(0, host.start(-1));
        Settings.beatLoops = false;
        assertEquals(1, host.start(1));
        host.tick(1_000_000);
        assertEquals(Stage.MIXING, MixStatus.current().stage());
        assertEquals(0, MixStatus.current().details.loopBeats);
        assertEquals(4, MixStatus.current().percent);
    }

    @Test public void bothDecksUseOneTempoStageAndReportOnlyAudibleStems() {
        for (StemMix.Mode mode : new StemMix.Mode[]{StemMix.Mode.AUTO, StemMix.Mode.VOCALS_FIRST, StemMix.Mode.BEAT_FIRST}) {
            Host pair = new Host();
            StemProcessingTest.Source model = new StemProcessingTest.Source();
            Settings.separation = model;
            Settings.stemMode = mode;
            pair.a.processor.startForTest(new AudioProcessor.AudioFormat(48000, 2, 2));
            pair.b.processor.startForTest(new AudioProcessor.AudioFormat(48000, 2, 4));
            pair.compose();
            assertEquals(1,pair.start(1));
            assertTrue(pair.tick(0));
            BlendProcessor.Bus a = BlendProcessor.forRenderer(pair.a);
            BlendProcessor.Bus b = BlendProcessor.forRenderer(pair.b);
            assertNotNull(a.stemDeck);
            assertNotNull(b.stemDeck);
            assertEquals(1f,pair.a.parameters.speed,0);
            assertEquals(1f,pair.b.parameters.speed,0);
            assertTrue(pair.tick(12_000_000));
            assertEquals(MixStatus.Stems.WAIT,MixStatus.current().stems);
            assertEquals(mode != StemMix.Mode.VOCALS_FIRST,MixStatus.current().skipLoop);
            assertEquals(.9375, b.speed / a.speed, .001);
            assertEquals(1f,pair.a.parameters.speed,0);
            ByteBuffer shortPcm = ByteBuffer.allocateDirect(960 * 4).order(ByteOrder.nativeOrder());
            ByteBuffer longPcm = ByteBuffer.allocateDirect(960 * 8).order(ByteOrder.nativeOrder());
            for (int i = 0; i < 960; i++) {
                shortPcm.putShort((short) 12288).putShort((short) 4096);
                longPcm.putFloat(.375f).putFloat(.125f);
            }
            int first = 0, second = 0;
            float left = 0, right = 0;
            for (int i = 0; i < 495; i++) {
                shortPcm.rewind();
                longPcm.rewind();
                pair.a.processor.queueInput(shortPcm);
                pair.b.processor.queueInput(longPcm);
                ByteBuffer ints = pair.a.processor.getOutput();
                ByteBuffer floats = pair.b.processor.getOutput();
                first += ints.remaining() / 4;
                second += floats.remaining() / 8;
                if (ints.hasRemaining()) left = ints.getShort() / 32768f;
                if (floats.hasRemaining()) right = floats.getFloat();
            }
            assertTrue(model.calls >= 2);
            assertTrue(pair.tick(12_250_000));
            assertEquals(mode != StemMix.Mode.BEAT_FIRST ? MixStatus.Stems.VOCALS :
                    MixStatus.Stems.BEAT, MixStatus.current().stems);
            assertEquals(mode == StemMix.Mode.BEAT_FIRST ? .25 : .125, left, .004);
            assertEquals(mode == StemMix.Mode.BEAT_FIRST ? .125 : .25, right, .004);
            assertTrue(first < second);
            model.manual = true;
            pair.tick(12_520_000);
            assertEquals(MixStatus.Stems.MANUAL,MixStatus.current().stems);
            pair.a.processor.endForTest();
            pair.b.processor.endForTest();
            while (!pair.a.processor.isEnded()) first += pair.a.processor.getOutput().remaining()/4;
            while (!pair.b.processor.isEnded()) second += pair.b.processor.getOutput().remaining()/8;
            assertEquals(495*960 / a.speed, first, 2);
            assertEquals(495*960 / b.speed, second, 2);
            AutoMix.reset(pair);
            assertNull(a.stemDeck);
            assertNull(b.stemDeck);
        }
    }
}
