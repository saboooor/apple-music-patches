package app.voidhack.extension.applemusic.automix;

import ca.saboor.discs.audio.mix.BeatLoop;
import ca.saboor.discs.audio.mix.MixRules;
import ca.saboor.discs.audio.mix.StemMix;
import com.google.android.exoplayer2.AudioFadeControl.FadePhase;
import com.google.android.exoplayer2.MediaPeriodHolder;
import com.google.android.exoplayer2.PlaybackParameters;
import com.google.android.exoplayer2.Renderer;
import com.google.android.exoplayer2.util.MediaClock;

/** Playback-thread state. Media time stops with the player during pauses and buffering. */
final class Mixer {
    private static final int SET_VOLUME = 2;
    private static final long LEVEL_INTERVAL_US = 20_000;
    private static final long TEMPO_INTERVAL_US = 200_000;

    static MixStatus.Stage tempoBlocker(Renderer output) {
        MediaClock clock = output.getMediaClock();
        return tempoBlocker(clock == null ? null : clock.getPlaybackParameters(), BlendProcessor.forRenderer(output));
    }

    private static MixStatus.Stage tempoBlocker(PlaybackParameters parameters, BlendProcessor.Bus bus) {
        if (parameters == null) return MixStatus.Stage.CLOCK;
        if (parameters.speed != 1) return MixStatus.Stage.SPEED;
        return bus != null && bus.encoding < 0 ? MixStatus.Stage.OUTPUT : null;
    }

    private static final class Deck {
        final Renderer renderer;
        final MediaClock clock;
        final PlaybackParameters initial;
        final BlendProcessor.Bus bus;
        private float lastSpeed;

        Deck(Renderer renderer) {
            this.renderer = renderer;
            clock = renderer.getMediaClock();
            initial = clock == null ? null : clock.getPlaybackParameters();
            bus = BlendProcessor.forRenderer(renderer);
            lastSpeed = initial == null ? 1 : initial.speed;
        }

        void volume(double level) throws Exception {
            renderer.handleMessage(SET_VOLUME, (float) Math.max(0, Math.min(1, level)));
        }

        boolean canStretch() {
            return tempoBlocker(initial, bus) == null;
        }

        boolean floating() {
            return bus != null && bus.encoding == StereoBlend.PCM_FLOAT;
        }

        void tempo(double speed) {
            if (initial == null) return;
            float requested = (float) Math.max(0.92, Math.min(1.08, speed));
            // Remember the target even if the incoming codec has not published its format yet.
            // Float output ignores the host speed API and instead stretches before the loop.
            if (bus != null) bus.speed = requested;
            // Do not ask Sonic to flush a primed stem queue on each tempo update.
            // The same downstream WSOLA path handles float and queued 16-bit PCM.
            if (floating() || bus != null && (bus.stemBuffer || bus.encoding == 0 && bus.canSeparate())) return;
            // The host can copy the previous clock's speed at the dominance switch.
            if (Math.abs(requested - lastSpeed) < 0.001 && (requested != initial.speed || requested == lastSpeed)
                    && Math.abs(clock.getPlaybackParameters().speed - requested) < 0.001) return;
            clock.setPlaybackParameters(requested == initial.speed ? initial :
                    new PlaybackParameters(requested, initial.pitch, initial.skipSilence));
            lastSpeed = requested;
        }

        void restore() {
            if (bus != null) bus.clear();
            if (initial == null || initial.speed == lastSpeed) return;
            try {
                clock.setPlaybackParameters(initial);
                lastSpeed = initial.speed;
            } catch (RuntimeException | LinkageError ignored) {
                // A skipped period can already be released.
            }
        }
    }

    private final Planner.Plan plan;
    private final Planner.Cue cue;
    private final Deck lead, follow;
    private final double risk;
    private final BeatLoop.Gate loop;
    private final StemMix stems;
    private boolean skipLoop;
    private final double middle;
    private long lastLevel = -LEVEL_INTERVAL_US, lastTempo = -TEMPO_INTERVAL_US;
    private FadePhase phase = FadePhase.FADE_OUT;
    private MixStatus status;

    void reportTo(MixStatus report) {
        status = report;
        report.skipLoop = skipLoop;
        report.cue(MixStatus.Stage.MIXING, plan, cue, lead.canStretch() && follow.canStretch(),
                lead.bus != null && follow.bus != null);
    }

    Mixer(Planner.Plan plan, Planner.Cue cue, Renderer out, Renderer in) {
        if (out == in) throw new IllegalStateException("Crossfade requires two renderers");
        this.plan = plan;
        this.cue = cue;
        lead = new Deck(out);
        follow = new Deck(in);
        risk = Settings.duck ? plan.centreRisk : 0;
        middle = MixRules.sharedTempo(cue.speed, 1);
        StemMix.Mode mode = Settings.stemMode;
        if (StemMix.eligible(mode, plan.beats > 0, plan.durationMs) &&
                lead.bus != null && follow.bus != null && lead.bus.canSeparate() && follow.bus.canSeparate()) {
            stems = new StemMix(mode);
            lead.bus.stemDeck = stems.outgoing;
            follow.bus.stemDeck = stems.incoming;
        } else stems = null;
        skipLoop = stems != null && !StemMix.allowBeatLoop(stems.order());
        loop = new BeatLoop.Gate(Settings.beatLoops && !skipLoop ? cue.loop : null);
    }

    FadePhase update(MediaPeriodHolder outgoing, long rendererUs) throws Exception {
        long time = lead.clock == null ? rendererUs : lead.clock.getPositionUs();
        long elapsed = Math.max(0, outgoing.toPeriodTime(time) - plan.startMs * 1000);
        long duration = plan.durationMs * 1000;
        boolean done = elapsed >= duration || lead.renderer.isEnded();
        if (!done && elapsed - lastLevel < LEVEL_INTERVAL_US) return phase;
        lastLevel = elapsed;
        double t = done ? 1 : (double) elapsed / duration;
        if (stems != null) {
            if (!lead.bus.canSeparate() || !follow.bus.canSeparate() || Settings.stemMode != stems.mode)
                stems.stop();
            else stems.update(t);
            // Decide before capture, never start a partial phrase or loop a vocal.
            if (cue.loop != null && elapsed / 1000 >= cue.loop.captureAtMs && !stems.stopped()
                    && stems.order() != StemMix.Mode.VOCALS_FIRST) skipLoop = true;
        }
        if (status != null) {
            status.skipLoop = skipLoop;
            status.stems = stemStatus(t);
            // The incoming format may become known after the first tick.
            status.floatTempo = lead.floating() || follow.floating();
            status.percent = done ? 100 : (int) (elapsed * 100 / duration);
            status.show(done ? MixStatus.Stage.FINISHED : MixStatus.Stage.MIXING);
        }
        double gain = cue.gain + (1 - cue.gain) * MixRules.ease((t - 0.55) / 0.45);
        MixRules.Gains gains = MixRules.gains(t, true, 1, gain);
        lead.volume(gains.outgoing);
        follow.volume(gains.incoming);
        if (done) {
            restore();
            phase = FadePhase.COMPLETED;
            return phase;
        }

        BeatLoop.Cue phrase = skipLoop ? null : loop.at(elapsed / 1000);
        boolean sweep = Settings.sweep;
        if (lead.bus != null) lead.bus.shape = StereoBlend.Shape.at(t, false, risk, phrase, sweep, plan.beats);
        if (follow.bus != null) follow.bus.shape = StereoBlend.Shape.at(t, true, risk, null, sweep, plan.beats);
        if (elapsed - lastTempo >= TEMPO_INTERVAL_US && Math.abs(cue.speed - 1) > 0.001) {
            lastTempo = elapsed;
            if (lead.canStretch() && follow.canStretch()) {
                // Meet at the geometric mean for the bass swap. Leave the incoming
                // renderer at native speed by the time the host releases the old one.
                // Ease the tempo back while the final repeats fade into live audio.
                double release = phrase == null ? 0.65 : 0.78;
                double adjustment = MixRules.tempoRamp(t, middle)
                        + (1 / cue.speed - middle) * MixRules.ease((t - release) / (1 - release));
                lead.tempo(adjustment);
                follow.tempo(cue.speed * adjustment);
            }
        }
        if (t >= 0.5) phase = FadePhase.FADE_IN;
        return phase;
    }

    private MixStatus.Stems stemStatus(double progress) {
        if (Settings.stemMode == StemMix.Mode.OFF) return MixStatus.Stems.OFF;
        if (Settings.separation != null && Settings.separation.manual()) return MixStatus.Stems.MANUAL;
        if (stems == null || stems.stopped() || !lead.bus.canSeparate() || !follow.bus.canSeparate() ||
                Settings.stemMode != stems.mode) return MixStatus.Stems.DRY;
        if (stems.active()) return stems.order() == StemMix.Mode.VOCALS_FIRST ?
                MixStatus.Stems.VOCALS : MixStatus.Stems.BEAT;
        return !stems.ready() && progress < 1 ?
                MixStatus.Stems.WAIT : MixStatus.Stems.DRY;
    }

    void restore() {
        if (stems != null) stems.stop();
        lead.restore();
        follow.restore();
    }
}
