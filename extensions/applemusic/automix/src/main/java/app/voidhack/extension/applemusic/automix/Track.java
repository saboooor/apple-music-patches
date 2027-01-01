package app.voidhack.extension.applemusic.automix;

import com.apple.android.music.mediaapi.models.AudioAnalysis;
import com.apple.android.music.mediaapi.models.audioanalysis.attributes.*;

import java.util.Arrays;
import java.util.Locale;

/** A bounded snapshot of the metadata the player already uses for Automatic crossfade. Times are in ms. */
final class Track {
    final long duration;
    final int[] beats, bars;
    final double beatMs, energy, melody, loudness;
    final int key, fadeEdge;
    private final Float[] curve;

    Track(long duration, int[] beats, int[] bars, double beatMs, double energy, double melody,
          double loudness, int key, int fadeEdge, Float[] curve) {
        this.duration = duration;
        this.beats = beats;
        this.bars = bars;
        this.beatMs = beatMs;
        this.energy = energy;
        this.melody = melody;
        this.loudness = loudness;
        this.key = key;
        this.fadeEdge = fadeEdge;
        this.curve = curve;
    }

    static Track from(AudioAnalysis analysis, long duration, boolean outgoing) {
        if (analysis == null || duration < 15_000 || duration > 7_200_000) return null;
        Beats rhythm = analysis.getBeats();
        if (rhythm == null) return null;
        int[] beats = times(rhythm.getBeatsInMilliseconds(), duration);
        int[] bars = times(rhythm.getBarsInMilliseconds(), duration);
        double bpm = value(analysis.getBPM(), outgoing);
        double beat = bpm >= 50 && bpm <= 225 ? 60_000 / bpm : Double.NaN;
        if (beats.length < 5 && (bars.length < 3 || !Double.isFinite(beat))) return null;

        Fades fades = analysis.getFades();
        Fade edge = fades == null ? null : outgoing ? fades.getFadeOut() : fades.getFadeIn();
        Integer time = edge == null ? null : outgoing ? edge.getStartInMilliseconds() : edge.getEndInMilliseconds();
        Loudness loudness = analysis.getLoudness();
        BaseLoudness level = loudness == null ? null : outgoing ? loudness.getEnding() : loudness.getBeginning();
        if (level == null && loudness != null) level = loudness.getMain();
        Key keys = analysis.getKey();
        BaseKey key = keys == null ? null : outgoing ? keys.getEnding() : keys.getBeginning();
        if (key == null && keys != null) key = keys.getMain();
        LoudnessCurve loudnessCurve = analysis.getLoudnessCurve();
        Float[] curve = loudnessCurve == null ? null : loudnessCurve.getValue();
        return new Track(duration, beats, bars, beat,
            metric(value(analysis.getEnergy(), outgoing)), metric(value(analysis.getMelodicness(), outgoing)),
            level == null ? Double.NaN : decibels(level.getValue()),
            key == null ? -1 : key(key.getTonic(), key.getMode()),
            time != null && time > 0 && time < duration ? time : -1,
            curve != null && curve.length >= 8 && curve.length <= 32768 ? curve : null);
    }

    private static double metric(double value) {
        return value >= 0 && value <= 1 ? value : Double.NaN;
    }

    private static double value(MainBegEnding metric, boolean outgoing) {
        if (metric == null) return Double.NaN;
        Double part = outgoing ? metric.getEnding() : metric.getBeginning();
        if (part == null || !Double.isFinite(part)) part = metric.getMain();
        return part == null ? Double.NaN : part;
    }

    private static double decibels(Number v) {
        if (v == null || !(v.doubleValue() >= -96 && v.doubleValue() <= 0)) return Double.NaN;
        return v.doubleValue();
    }

    /** Average across the cue, ignoring missing entries and curves with unknown units. */
    double level(long start, long length) {
        if (curve == null) return loudness;
        int first = (int) Math.max(0, start * curve.length / duration);
        int end = (int) Math.min(curve.length, 1 + (start + length) * curve.length / duration);
        int count = 0;
        double sum = 0;
        for (int i = first; i < end; i++) {
            double db = decibels(curve[i]);
            if (Double.isFinite(db) && db < 0) {
                sum += db;
                count++;
            }
        }
        return count > 0 ? sum / count : loudness;
    }

    static int[] times(Integer[] values, long duration) {
        if (values == null || values.length > 32768) return new int[0];
        int[] result = new int[values.length];
        int n = 0;
        for (Integer value : values) {
            if (value == null || value < 0 || value >= duration) continue;
            if (n > 0 && value < result[n - 1]) return new int[0];
            if (n == 0 || value > result[n - 1]) result[n++] = value;
        }
        return Arrays.copyOf(result, n);
    }

    static int key(String note, String mode) {
        if (note == null || mode == null) return -1;
        String root = note.trim().toUpperCase(Locale.ROOT).replace('♯', '#').replace('♭', 'B');
        String scale = mode.trim().toLowerCase(Locale.ROOT);
        int base;
        if (scale.equals("major") || scale.equals("maj")) base = 0;
        else if (scale.equals("minor") || scale.equals("min")) base = 12;
        else return -1;
        if (root.length() < 1 || root.length() > 2) return -1;
        int pitch = "C D EF G A B".indexOf(root.charAt(0));
        if (pitch < 0 || root.charAt(0) == ' ') return -1;
        if (root.length() == 2) {
            if (root.charAt(1) == '#') pitch++;
            else if (root.charAt(1) == 'B') pitch--;
            else return -1;
        }
        return base + (pitch + 12) % 12;
    }
}
