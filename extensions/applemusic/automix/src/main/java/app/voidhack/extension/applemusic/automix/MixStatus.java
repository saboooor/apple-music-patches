package app.voidhack.extension.applemusic.automix;

import com.google.android.exoplayer2.AudioFadeControl;

import java.lang.ref.WeakReference;

/**
 * One short-lived report per pair. Late analysis can only update its own report.
 * The UI samples these values on the main thread. No views, titles or media are retained here.
 */
final class MixStatus {
    enum Stems { OFF, WAIT, DRY, MANUAL, VOCALS, BEAT }

    enum Stage {
        WAITING, AUTOMATIC, NO_NEXT, INELIGIBLE, SAME_SONG, ALBUM, ANALYZING,
        METADATA, CURRENT_BEAT, NEXT_BEAT, TEMPO, NO_CUE, PREPARING, READY,
        BUFFER, OUTPUT, CLOCK, SPEED, LATE, SEEK, FALLBACK, STARTING, MIXING, PAUSED, FINISHED;

        boolean stock() {
            switch (this) {
                case METADATA: case CURRENT_BEAT: case NEXT_BEAT: case TEMPO: case NO_CUE:
                case BUFFER: case OUTPUT: case CLOCK: case SPEED: case LATE: case SEEK: case FALLBACK: return true;
                default: return false;
            }
        }

        boolean detailed() {
            return this == READY || this == STARTING || this == MIXING || this == PAUSED;
        }
    }

    static final class Details {
        final long startMs, durationMs;
        final int cueMs, loopBeats;
        final boolean ramp, stereo, duck;

        Details(Planner.Plan plan, Planner.Cue cue, boolean stretch, boolean stereo, boolean running) {
            startMs = plan.startMs;
            durationMs = plan.durationMs;
            cueMs = cue.positionMs;
            ramp = stretch && Math.abs(cue.speed - 1) > 0.001;
            this.stereo = stereo;
            duck = stereo && (!running || Settings.duck) && plan.centreRisk >= 0.5;
            loopBeats = stereo && (!running || Settings.beatLoops) && cue.loop != null ? cue.loop.beats : 0;
        }
    }

    private static final MixStatus IDLE = new MixStatus(null, Stage.WAITING);
    private static volatile MixStatus current = IDLE;
    private final WeakReference<AudioFadeControl> owner;
    private volatile boolean blocked;
    private volatile Stage stage;
    volatile Details details;
    volatile int percent;
    volatile boolean floatTempo;
    volatile boolean skipLoop;
    volatile Stems stems = Stems.OFF;

    private MixStatus(AudioFadeControl control, Stage stage) {
        owner = new WeakReference<>(control);
        this.stage = stage;
    }

    static MixStatus current() {
        MixStatus status = current;
        return status.owner.get() == null ? IDLE : status;
    }

    static MixStatus begin(AudioFadeControl control, Stage stage) {
        MixStatus status = new MixStatus(control, stage);
        current = status;
        return status;
    }

    static void reset(AudioFadeControl control) {
        MixStatus last = current;
        if (last.owner.get() == control && last.stage != Stage.AUTOMATIC) current = IDLE;
    }

    // Apple's repeat, sequential album and media-type checks run before the composition job.
    static void eligibility(AudioFadeControl control, boolean eligible) {
        MixStatus last = current;
        if (last.owner.get() != control) {
            if (eligible) return;
            last = begin(control, Stage.WAITING);
        }
        last.blocked = !eligible;
    }

    Stage stage() {
        return blocked && stage != Stage.AUTOMATIC ? Stage.INELIGIBLE : stage;
    }

    void show(Stage next) {
        if (stage != next) stage = next;
    }

    void cue(Stage next, Planner.Plan plan, Planner.Cue cue, boolean stretch, boolean stereo) {
        details = new Details(plan, cue, stretch, stereo, next == Stage.MIXING);
        show(next);
    }
}
