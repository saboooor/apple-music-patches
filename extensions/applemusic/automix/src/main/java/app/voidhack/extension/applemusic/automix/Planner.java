package app.voidhack.extension.applemusic.automix;

import ca.saboor.discs.audio.mix.BeatLoop;
import ca.saboor.discs.audio.mix.MixRules;
import ca.saboor.discs.audio.mix.Overlap;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/** Runs on the player's composition job. The playback thread only checks an already scored list. */
final class Planner {
    private static final double LIMIT = 0.08;
    private static final int MIN_HEADROOM_MS = 1_500;

    static final class Cue {
        final int positionMs;
        final double speed, gain, score;
        final BeatLoop.Cue loop;

        Cue(int positionMs, double speed, double gain, double score, BeatLoop.Cue loop) {
            this.positionMs = positionMs;
            this.speed = speed;
            this.gain = gain;
            this.score = score;
            this.loop = loop;
        }
    }

    static final class Plan {
        final long startMs, durationMs;
        final int beats;
        final double centreRisk;
        final List<Cue> cues;
        // Linked on the composition worker before publication. Playback never rescans a grid.
        Plan shorter;

        Plan(long start, long duration, int beats, double risk, List<Cue> cues) {
            startMs = start;
            durationMs = duration;
            this.beats = beats;
            centreRisk = risk;
            this.cues = cues;
        }

        /** A later cue may win on paper but still be outside the decoded segment. */
        Cue buffered(long bufferedMs) {
            return buffered(bufferedMs, true);
        }

        Cue buffered(long bufferedMs, boolean canStretch) {
            for (Cue cue : cues) {
                if (!canStretch && Math.abs(cue.speed - 1) > 0.002) continue;
                long needed = cue.positionMs + Math.max(MIN_HEADROOM_MS,
                        (long) Math.ceil(durationMs * Math.max(1, cue.speed)));
                if (bufferedMs >= needed) return cue;
            }
            return null;
        }
    }

    private static final class Pulse {
        final double ms, confidence;

        Pulse(double ms, double confidence) {
            this.ms = ms;
            this.confidence = confidence;
        }
    }

    // Record how far the best candidate got during the existing grid search. A rejected
    // cue is not necessarily a tempo mismatch, even when both tracks have BPM metadata.
    static final class Search {
        boolean outgoingPulse, introSearched, incomingPulse, matched;

        MixStatus.Stage reason() {
            if (!outgoingPulse) return MixStatus.Stage.CURRENT_BEAT;
            if (introSearched && !incomingPulse) return MixStatus.Stage.NEXT_BEAT;
            if (incomingPulse && !matched) return MixStatus.Stage.TEMPO;
            return MixStatus.Stage.NO_CUE;
        }
    }

    static Plan choose(Track out, Track in, boolean extended) {
        return choose(out, in, extended, new Search());
    }

    static Plan choose(Track out, Track in, boolean extended, Search search) {
        if (out == null || in == null) return null;
        double harmonic = MixRules.harmony(out.key, in.key);
        double risk = Double.isFinite(out.melody) && Double.isFinite(in.melody)
            ? MixRules.overlapRisk(out.melody, in.melody) : 0;

        long earliest = Math.max(out.duration * 2 / 3, out.duration - 45_000);
        // Prefer the last clean bar before a known long fade, never an arbitrary part of the chorus.
        if (extended && harmonic >= .32 && risk < .5 && out.duration >= 60_000 &&
                out.fadeEdge >= earliest && out.duration - out.fadeEdge > 4_000) {
            Plan early = ending(out, in, out.fadeEdge, earliest, harmonic, risk, true, true, search);
            if (early != null) return early;
        }
        return ending(out, in, out.duration, earliest, harmonic, risk, extended, false, search);
    }

    private static Plan ending(Track out, Track in, long end, long earliest, double harmonic, double risk,
                               boolean extended, boolean early, Search search) {
        double budget = Math.min(end - earliest, Overlap.budget(out.duration, in.duration));
        int limit = Overlap.preferredBeats(1, 1, harmonic, risk, 1);
        Plan first = null, previous = null;
        for (; limit > 0; limit = Overlap.shorter(limit)) {
            Plan candidate = window(out, in, end, earliest, budget, limit, harmonic, risk, extended, early, search);
            if (candidate == null || previous != null && candidate.startMs <= previous.startMs) continue;
            if (first == null) first = candidate;
            else previous.shorter = candidate;
            previous = candidate;
        }
        return first;
    }

    private static Plan window(Track out, Track in, long end, long earliest, double budget, int limit,
                               double harmonic, double risk, boolean extended, boolean early, Search search) {
        // Use downbeats if both grids contain a suitable one. A bare beat is the fallback.
        for (int[] grid : new int[][] { out.bars, out.beats }) {
            for (int i = grid.length - 1; i >= 0; i--) {
                int start = grid[i];
                if (start < earliest || start < end - budget - 5_000) break;
                if (start >= end - 1800) continue;
                Pulse pulse = measure(out, start);
                if (pulse == null) continue;
                search.outgoingPulse = true;
                int beats = Overlap.fit(limit, pulse.ms, budget);
                if (beats == 0) continue;
                long length = Math.round(beats * pulse.ms);
                if (start + length > end + 20 || start + length < end - 4 * pulse.ms - 100) continue;
                if (beats > 16 && !stable(out, start, length, pulse)) continue;
                List<Cue> cues = entries(out, in, start, pulse, beats, length, harmonic, risk, extended, early, search);
                if (!cues.isEmpty()) return new Plan(start, length, beats, risk, cues);
            }
        }
        return null;
    }

    private static List<Cue> entries(Track out, Track in, int start, Pulse pulse, int beats, long length,
                                     double harmonic, double risk, boolean extended, boolean early, Search search) {
        List<Cue> cues = new ArrayList<>();
        double leadDb = out.level(start, length);
        long last = Math.min(extended ? 60_000 : 4_000, in.duration / 3);
        double energy = Double.isFinite(out.energy) && Double.isFinite(in.energy)
                ? 1 - Math.abs(out.energy - in.energy) : 0.5;
        if (early && (energy < 0.65 || pulse.confidence < 0.8)) return cues;
        search.introSearched = true;
        for (int[] grid : new int[][] { in.bars, in.beats }) {
            for (int cue : grid) {
                if (cue > last) break;
                if (grid == in.beats && !cues.isEmpty() && cue > 1_000 && in.bars.length > 0) break;
                Pulse next = measure(in, cue);
                if (next == null) continue;
                search.incomingPulse = true;
                double speed = MixRules.match(pulse.ms, next.ms, 1.0, LIMIT);
                if (speed == 0) continue;
                search.matched = true;
                double incomingMs = length * Math.max(speed, 1.0);
                if (cue + incomingMs + MIN_HEADROOM_MS >= in.duration || incomingMs > in.duration / 3.0) continue;
                double confidence = Math.min(pulse.confidence, next.confidence);
                if (beats > 16 && !stable(in, cue, Math.round(incomingMs), next)) continue;
                if (early && (next.confidence < 0.8 || Math.abs(speed - 1) > 0.04)) continue;
                double followDb = in.level(cue, length);
                if (leadDb < -52 || followDb < -52) continue;
                double similarity = energy;
                double gain = 1;
                if (Double.isFinite(leadDb) && Double.isFinite(followDb)) {
                    double delta = leadDb - followDb;
                    similarity = 0.45 * energy + 0.55 * Math.max(0, 1 - Math.abs(delta) / 12);
                    gain = Math.min(1, Math.max(0.5, Math.pow(10, delta / 20)));
                }
                if (beats > Overlap.preferredBeats(confidence, speed, harmonic, risk, similarity)) continue;
                double score = MixRules.score(confidence, speed, LIMIT,
                        similarity, harmonic, risk, cue);
                if (grid == in.bars) score += 0.045;
                if (in.fadeEdge > 0 && cue + length / 2 < in.fadeEdge) score -= 0.12;
                // A small gain in the score is insufficient reason to skip a good intro.
                if (cue > 4_000) score -= 0.035;
                BeatLoop.Cue loop = BeatLoop.plan(pulse.ms, beats, confidence, risk, MixRules.sharedTempo(speed, 1));
                cues.add(new Cue(cue, speed, gain, score, loop));
            }
        }
        cues.sort((a, b) -> Double.compare(b.score, a.score));
        return cues;
    }

    /** A short stable opening alone cannot establish the grid for a long overlap. */
    private static boolean stable(Track track, int start, long length, Pulse pulse) {
        boolean bars = track.beats.length < 5;
        int[] grid = bars ? track.bars : track.beats;
        int at = Arrays.binarySearch(grid, start);
        if (at < 0) at = -at - 1;
        if (at > 0 && (at >= grid.length || start - grid[at - 1] < grid[at] - start)) at--;
        double step = pulse.ms * (bars ? 4 : 1);
        int count = (int) Math.ceil(length / step - .01);
        if (at + count > grid.length) return false;
        for (int i = 1; i < count; i++) {
            if (Math.abs(grid[at + i] - grid[at] - i * step) > pulse.ms * .20) return false;
        }
        return true;
    }

    /** Use a local run of intervals so a tempo change elsewhere cannot move this transition. */
    private static Pulse measure(Track track, int at) {
        boolean barOnly = track.beats.length < 5;
        int[] grid = barOnly ? track.bars : track.beats;
        int slot = Arrays.binarySearch(grid, at);
        if (slot < 0) slot = -slot - 1;
        if (slot >= grid.length || slot > 0 && at - grid[slot - 1] < grid[slot] - at) slot--;
        if (slot < 0 || Math.abs(grid[slot] - at) > 85) return null;
        int span = Math.min(grid.length - 1, barOnly ? 4 : 12);
        int first = Math.min(slot, grid.length - 1 - span);
        int divisor = barOnly ? 4 : 1;
        double step = (grid[first + span] - grid[first]) / (double) (span * divisor);
        if (step < 265 || step > 1200) return null;
        double worst = 0;
        for (int k = first; k < first + span; k++) {
            double interval = (grid[k + 1] - grid[k]) / (double) divisor;
            worst = Math.max(worst, Math.abs(interval / step - 1));
        }
        if (worst > 0.12) return null;
        if (Double.isFinite(track.beatMs) && MixRules.match(step, track.beatMs, 1, 0.10) == 0) return null;
        return new Pulse(step, (barOnly ? 0.88 : 1) - 2 * worst);
    }

    private Planner() {}
}
