package app.voidhack.extension.applemusic.automix;

import static org.junit.Assert.*;

import ca.saboor.discs.audio.mix.MixRules;
import org.junit.Test;

public class PlannerTest {
    static int[] grid(int duration, double beat, int offset) {
        int[] grid = new int[(int) Math.ceil((duration - offset) / beat)];
        for (int i = 0; i < grid.length; i++) grid[i] = (int) Math.round(offset + i * beat);
        return grid;
    }

    static Track track(double bpm, int offset, int key, double melody, int fade) {
        double beat = 60000 / bpm;
        return new Track(180_000, grid(180_000, beat, offset), grid(180_000, beat * 4, offset),
                beat, 0.75, melody, -13, key, fade, null);
    }

    @Test public void fractionalTempoAndCuesUseTheTwoActualGrids() {
        Track out = track(120, 125, 0, 0.1, -1);
        Planner.Plan plan = Planner.choose(out, track(128, 224, 21, 0.8, -1), false);
        assertNotNull(plan);
        assertEquals(24_000, plan.durationMs);
        assertEquals(125, plan.startMs % 2000);
        assertTrue(plan.startMs + plan.durationMs <= out.duration);
        Planner.Cue cue = plan.buffered(30_000);
        assertNotNull(cue);
        assertEquals(224, cue.positionMs);
        assertNotNull(cue.loop);
        assertEquals(4, cue.loop.beats);
        assertEquals(10_000, cue.loop.captureAtMs);
        assertEquals(2000 * Math.sqrt(cue.speed), cue.loop.phraseMs, .001);
        assertEquals(0.9375, cue.speed, 0.001);
        assertNull(plan.buffered(1000));
    }

    @Test public void octaveAliasesAndLimits() {
        for (double bpm : new double[]{75, 150}) {
            Planner.Plan plan = Planner.choose(track(bpm, 0, -1, 0, -1),
                    track(bpm == 75 ? 150 : 75, 0, -1, 0, -1), false);
            assertNotNull(plan);
            assertEquals(1, plan.cues.get(0).speed, 0.0001);
        }
        assertNull(Planner.choose(track(120, 0, 0, 0, -1), track(140, 0, 0, 0, -1), true));
        assertNull(Planner.choose(null, null, false));
        assertEquals(1.08, MixRules.match(500, 540, 1, 0.08), 0.0001);
        assertEquals(0, MixRules.match(500, 541, 1, 0.08), 0.0001);
    }

    @Test public void badMetadataIsNeutralAndInconsistentGridsFallBack() {
        assertArrayEquals(new int[]{0,500,1000}, Track.times(new Integer[]{-1,0,null,500,500,1000,2000}, 2000));
        assertEquals(0, Track.times(new Integer[]{0, 750, 500}, 2000).length);
        assertEquals(-1, Track.key(null, "minor"));
        assertEquals(-1, Track.key("A", null));
        assertEquals(1, Track.key("D♭", "major"));
        assertEquals(13, Track.key("C#", "min"));
        assertTrue(MixRules.harmony(0, 21) > MixRules.harmony(0, 6));
        Track irregular = track(120, 0, -1, 0, -1);
        for (int i = 0; i < irregular.beats.length; i += 2) irregular.beats[i] += 180;
        assertNull(Planner.choose(irregular, track(120, 0, -1, 0, -1), true));
    }

    @Test public void collidingVocalsAndDistantKeysCutOverlapToEightBeats() {
        Track lead = track(120, 0, 0, 0.9, -1);
        Planner.Plan clash = Planner.choose(lead, track(120, 0, 6, 0, -1), false);
        assertEquals(4000, clash.durationMs);
        assertEquals(1, clash.cues.get(0).loop.beats);
        assertEquals(0, clash.centreRisk, 0);
        Planner.Plan voices = Planner.choose(lead, track(120, 0, 0, 0.9, -1), false);
        assertEquals(4000, voices.durationMs);
        assertEquals(1, voices.centreRisk, 0);
        assertNull(voices.cues.get(0).loop);
        Planner.Plan compatible = Planner.choose(lead, track(120, 0, 21, 0.1, -1), false);
        assertEquals(32_000, compatible.durationMs);
        assertEquals(8, compatible.cues.get(0).loop.beats);
        assertEquals(12_000, compatible.cues.get(0).loop.captureAtMs);
    }

    @Test public void longFadeChoicesRequireOptInAndActuallyBufferedIncomingAudio() {
        Track out = track(120, 0, 0, 0.2, 155_000);
        Track in = track(120, 0, 0, 0.2, 22_000);
        Planner.Plan plain = Planner.choose(out, in, false);
        assertEquals(148_000, plain.startMs);
        assertTrue(plain.cues.get(0).positionMs <= 4_000);
        Planner.Plan extended = Planner.choose(out, in, true);
        assertTrue(extended.startMs >= 135_000 && extended.startMs + extended.durationMs <= 155_000);
        assertTrue(extended.cues.get(0).positionMs >= 12_000);
        assertEquals(0, extended.buffered(extended.durationMs + 1_000).positionMs);
        assertEquals(extended.cues.get(0), extended.buffered(60_000));
        assertNull(extended.buffered(extended.durationMs - 1));
    }

    @Test public void laterWindowsStayOnTheGridAndNeverExtendPastTheEnd() {
        Planner.Plan plan = Planner.choose(track(120, 0, 0, .2, -1), track(120, 0, 0, .2, -1), false);
        for (int ms : new int[]{32000, 24000, 16000, 12000, 8000, 6000, 4000}) {
            assertNotNull(plan);
            assertEquals(ms, plan.durationMs);
            assertEquals(180_000 - ms, plan.startMs);
            assertNotNull(plan.buffered(ms));
            assertNull(plan.buffered(ms - 1));
            plan = plan.shorter;
        }
        assertNull(plan);
    }

    @Test public void aBreakOutsideTheOpeningBarPreventsALongDriftingMix() {
        Track out = track(120, 0, 0, .2, -1);
        // The last ten seconds have a grid discontinuity beyond the first 12 observed intervals.
        for (int i = 340; i < out.beats.length; i++) out.beats[i] += 140;
        Planner.Plan result = Planner.choose(out, track(120, 0, 0, .2, -1), false);
        assertNotNull(result);
        assertTrue(result.durationMs <= 8_000);
    }

    @Test public void gainIsBoundedAndMissingMeasurementsDoNotBoost() {
        Track a = track(120, 0, -1, 0, -1);
        for (double db : new double[]{ Double.NaN, -30, -2 }) {
            Track b = new Track(a.duration, a.beats, a.bars, a.beatMs, 0.75, 0.2, db, -1, -1, null);
            Planner.Cue entry = Planner.choose(a, b, false).buffered(40_000);
            assertEquals(db == -2 ? 0.5 : 1, entry.gain, 0.00001);
        }
    }

    @Test public void reportDistinguishesTheUnstableSideFromARejectedWindow() {
        Track stable = track(120, 0, 0, 0, -1);
        Track irregular = track(120, 0, 0, 0, -1);
        for (int i = 0; i < irregular.beats.length; i += 2) irregular.beats[i] += 180;
        Planner.Search search = new Planner.Search();
        assertNull(Planner.choose(irregular, stable, false, search));
        assertEquals(MixStatus.Stage.CURRENT_BEAT, search.reason());
        search = new Planner.Search();
        assertNull(Planner.choose(stable, irregular, false, search));
        assertEquals(MixStatus.Stage.NEXT_BEAT, search.reason());
        Track quiet = new Track(stable.duration, stable.beats, stable.bars, stable.beatMs,
                0, 0, -70, 0, -1, null);
        search = new Planner.Search();
        assertNull(Planner.choose(stable, quiet, false, search));
        assertEquals(MixStatus.Stage.NO_CUE, search.reason());
    }

    @Test public void readyPreviewGivesWayToTheBufferedCueAndActualEffects() {
        Planner.Plan plan = Planner.choose(track(120, 0, 0, 0.2, 155_000),
                track(120, 0, 0, 0.2, 22_000), true);
        MixStatus.Details preview = new MixStatus.Details(plan, plan.cues.get(0), true, true, false);
        MixStatus.Details actual = new MixStatus.Details(plan, plan.buffered(plan.durationMs + 1_000), false, false, true);
        assertTrue(preview.cueMs >= 12_000);
        assertEquals(0, actual.cueMs);
        assertFalse(actual.ramp);
        assertFalse(actual.stereo);
        assertFalse(actual.duck);
        assertEquals(0, actual.loopBeats);
        assertEquals(preview.startMs, actual.startMs);
    }
}
