package app.voidhack.extension.applemusic.automix;

import android.util.Log;
import app.voidhack.extension.applemusic.automix.MixStatus.Stage;
import com.apple.android.music.mediaapi.models.AudioAnalysis;
import com.apple.android.music.playback.model.PlayerMediaItem;
import com.google.android.exoplayer2.AudioFadeControl;
import com.google.android.exoplayer2.AudioFadeControl.FadePhase;
import com.google.android.exoplayer2.MediaPeriodHolder;
import com.google.android.exoplayer2.Renderer;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.Collections;
import java.util.Map;
import java.util.WeakHashMap;

/** Entry points inserted by the patch. The original methods remain available on every fallback. */
public final class AutoMix {
    private static final String TAG = "SabAutoMix";
    private static final int STOCK = -1, WAIT = 0, START = 1;
    private static final Map<AudioFadeControl, Session> sessions =
            Collections.synchronizedMap(new WeakHashMap<>());

    /** Private members are checked by the patch before installation and resolved once per pair. */
    private static final class Host {
        final Field ready, phase, paused, renderers, stockStart;
        final Method item;

        Host(Class<?> owner) throws ReflectiveOperationException {
            ready = field(owner, "transitionDataAvailable");
            phase = field(owner, "fadePhase");
            paused = field(owner, "paused");
            renderers = field(owner, "renderers");
            stockStart = field(owner, "secondTrackOffsetUs");
            item = owner.getDeclaredMethod("getPlayerMediaItemFromPeriodHolder", MediaPeriodHolder.class);
            item.setAccessible(true);
        }

        private static Field field(Class<?> owner, String name) throws ReflectiveOperationException {
            Field f = owner.getDeclaredField(name);
            f.setAccessible(true);
            return f;
        }

        String id(AudioFadeControl control, MediaPeriodHolder holder) throws ReflectiveOperationException {
            PlayerMediaItem item = (PlayerMediaItem) this.item.invoke(control, holder);
            return item == null ? null : item.getSubscriptionStoreId();
        }
    }

    private static final class Session {
        final Host host;
        final MixStatus status;
        final String leadId, followId;
        final long thread = Thread.currentThread().getId();
        final long leadDuration, followDuration;
        int received;
        boolean stockCueChecked;
        Track lead;
        volatile Planner.Plan plan;
        MediaPeriodHolder out, in;
        Planner.Cue cue;
        Mixer mixer;

        Session(AudioFadeControl control, PlayerMediaItem a, PlayerMediaItem b) throws ReflectiveOperationException {
            host = new Host(control.getClass());
            leadId = a.getSubscriptionStoreId();
            followId = b.getSubscriptionStoreId();
            leadDuration = a.getDuration();
            followDuration = b.getDuration();
            status = MixStatus.begin(control, Stage.ANALYZING);
        }

        boolean matches(AudioFadeControl control, MediaPeriodHolder a, MediaPeriodHolder b)
                throws ReflectiveOperationException {
            if (a == null || b == null || !a.prepared || !b.prepared || b.info.startPositionUs != 0) return false;
            if (out != null) return a == out && b == in;
            if (Math.abs(a.info.durationUs / 1000 - leadDuration) > 1500 ||
                    Math.abs(b.info.durationUs / 1000 - followDuration) > 1500 ||
                    !leadId.equals(host.id(control, a)) || !followId.equals(host.id(control, b))) return false;
            out = a;
            in = b;
            return true;
        }

        void clear() {
            if (mixer != null) mixer.restore();
            mixer = null;
            lead = null;
            plan = null;
        }
    }

    /** Called on the composition worker. Leave sequential album tracks and repeat playback alone. */
    public static void begin(AudioFadeControl control, PlayerMediaItem out, PlayerMediaItem in) {
        try {
            if (control.getCrossFadePhase() != FadePhase.IDLE) return;
            // The player can enqueue another job before the first one publishes its result.
            // A redundant job skips prepareFeature, so it must not erase the published plan.
            Session previous = sessions.get(control);
            if (previous != null && previous.plan != null && previous.host.ready.getBoolean(control)) return;
            reset(control);
            if (!Settings.enabled) return;
            if (control.getCrossFadeState() != 0 || out == null || in == null) {
                MixStatus.begin(control, control.getCrossFadeState() != 0 ? Stage.AUTOMATIC : Stage.NO_NEXT);
                return;
            }
            String id = out.getSubscriptionStoreId();
            String other = in.getSubscriptionStoreId();
            if (id == null || other == null || id.isEmpty() || other.isEmpty()) {
                MixStatus.begin(control, Stage.METADATA);
                return;
            }
            if (id.equals(other)) {
                MixStatus.begin(control, Stage.SAME_SONG);
                return;
            }
            String album = out.getAlbumSubscriptionStoreId();
            if (album != null && !album.isEmpty() && album.equalsIgnoreCase(in.getAlbumSubscriptionStoreId()) &&
                    out.getAlbumDiscNumber() == in.getAlbumDiscNumber() &&
                    out.getAlbumTrackNumber() + 1 == in.getAlbumTrackNumber()) {
                MixStatus.begin(control, Stage.ALBUM);
                return;
            }
            sessions.put(control, new Session(control, out, in));
        } catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
            fail(control, e);
        }
    }

    /** Two synchronous prepareFeature calls supply the existing analyses, in playback order. */
    public static void feature(AudioFadeControl control, AudioAnalysis analysis, long duration) {
        Session s = sessions.get(control);
        if (s == null || s.thread != Thread.currentThread().getId() || s.received >= 2) return;
        try {
            boolean first = s.received++ == 0;
            if (duration != (first ? s.leadDuration : s.followDuration)) {
                s.status.show(Stage.METADATA);
                return;
            }
            Track track = Track.from(analysis, duration, first);
            if (track == null) {
                if (first || s.lead != null) {
                    s.status.show(analysis == null ? Stage.METADATA : first ? Stage.CURRENT_BEAT : Stage.NEXT_BEAT);
                }
                s.lead = null;
            } else if (first) {
                s.lead = track;
            } else if (s.lead != null) {
                Planner.Search search = new Planner.Search();
                Planner.Plan plan = Planner.choose(s.lead, track, Settings.extended, search);
                s.lead = null;
                if (plan == null) s.status.show(search.reason());
                else {
                    s.status.cue(Stage.PREPARING, plan, plan.cues.get(0), true, true);
                    // Publish the plan only after its preview is ready for the playback thread.
                    s.plan = plan;
                }
            }
        } catch (RuntimeException | LinkageError e) {
            fail(control, e);
        }
    }

    /** Only suppress the stock pre-fade after the host has published a plan for these exact periods. */
    public static boolean hold(AudioFadeControl control, MediaPeriodHolder out, long rendererUs) {
        Session s = sessions.get(control);
        if (s == null || s.plan == null || s.cue != null || out == null) return false;
        try {
            if (!Settings.enabled || control.getCrossFadeState() != 0 || !s.host.ready.getBoolean(control)
                    || control.getCrossFadePhase() != FadePhase.IDLE) return false;
            Planner.Plan window = s.plan;
            long now = out.toPeriodTime(rendererUs);
            while (window != null && now >= window.startMs * 1000 + 100_000) window = window.shorter;
            if (window == null || !s.matches(control, out, out.getNext())) return false;
            s.status.show(Stage.READY);
            return true;
        } catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
            fail(control, e);
            return false;
        }
    }

    /** Invoked inside the player's existing readiness, type, repeat and crossfade checks. */
    public static int start(AudioFadeControl control, MediaPeriodHolder out, MediaPeriodHolder in, long rendererUs) {
        Session s = sessions.get(control);
        if (s == null || s.plan == null || s.cue != null) return STOCK;
        try {
            if (!Settings.enabled || control.getCrossFadeState() != 0) return STOCK;
            if (!s.host.ready.getBoolean(control) || !s.matches(control, out, in)) {
                s.status.show(Stage.FALLBACK);
                return STOCK;
            }
            s.status.show(Stage.READY);
            long now = out.toPeriodTime(rendererUs);
            long late = now - s.plan.startMs * 1000;
            // The original player can only start within 100 ms of its own cue. If it would
            // start earlier, hand control back before that window closes on a slow connection.
            long stockStart = s.host.stockStart.getLong(control);
            if (late < 0 && (s.stockCueChecked || stockStart <= 0 || now < stockStart - 100_000)) return WAIT;
            Renderer lead = ((Renderer[]) s.host.renderers.get(control))[out.getRendererIdx()];
            long buffered = in.getBufferedPositionUs() / 1000;
            Stage blocker = Mixer.tempoBlocker(lead);
            boolean stretch = blocker == null;
            Planner.Cue cue = s.plan.buffered(buffered, stretch);
            // A long overlap may precede the first fully buffered period. Keep
            // the original seek deadline and only switch to a later, verified bar.
            Planner.Plan retry = null;
            if (late >= 100_000 || cue == null) {
                for (Planner.Plan next = s.plan.shorter; next != null; next = next.shorter) {
                    long delay = now - next.startMs * 1000;
                    if (delay >= 100_000) continue;
                    Planner.Cue available = next.buffered(buffered, stretch);
                    if (available == null) {
                        if (delay < 0 && retry == null) retry = next;
                        continue;
                    }
                    s.plan = next;
                    s.status.cue(Stage.READY, next, available, stretch, true);
                    cue = available;
                    late = delay;
                    break;
                }
            }
            // With a long blend the first cue can precede the start of preloading.
            // Give the next bar a chance, but never wait past Apple's own decision.
            if ((cue == null || late >= 100_000) && retry != null && stretch && buffered >= 0
                    && stockStart > 0 && now < stockStart - 100_000) {
                s.plan = retry;
                s.status.cue(Stage.READY, retry, retry.cues.get(0), true, true);
                return WAIT;
            }
            if (late < 0 && cue != null) {
                if (!s.stockCueChecked && cue != s.plan.cues.get(0)) {
                    s.status.cue(Stage.READY, s.plan, cue, stretch, true);
                }
                s.stockCueChecked = stockStart > 0 && now >= stockStart - 100_000;
                return WAIT;
            }
            if (late >= 100_000 || cue == null) {
                Stage reason = late >= 100_000 ? Stage.LATE
                        : blocker != null && s.plan.buffered(buffered) != null ? blocker : Stage.BUFFER;
                fallback(control, reason);
                return STOCK;
            }
            if (cue.positionMs > 0) {
                long actual = in.mediaPeriod.seekToUs(cue.positionMs * 1000L);
                if (actual < 0 || Math.abs(actual - cue.positionMs * 1000L) > 80_000) {
                    in.mediaPeriod.seekToUs(0);
                    fallback(control, Stage.SEEK);
                    return STOCK;
                }
                in.info = in.info.copyWithStartPositionUs(actual);
            }
            s.cue = cue;
            s.host.phase.set(control, FadePhase.FADE_OUT);
            s.status.cue(Stage.STARTING, s.plan, cue, stretch, true);
            return START;
        } catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
            fail(control, e);
            return STOCK;
        }
    }

    /** Called after the host has actually enabled both renderers. */
    public static boolean tick(AudioFadeControl control, MediaPeriodHolder out, MediaPeriodHolder in, long rendererUs) {
        Session s = sessions.get(control);
        if (s == null || s.cue == null) return false;
        try {
            if (s.out != out || s.in != in) {
                reset(control);
                return false;
            }
            if (s.host.paused.getBoolean(control)) {
                s.status.show(Stage.PAUSED);
                return true;
            }
            if (s.mixer == null) {
                Renderer[] renderers = (Renderer[]) s.host.renderers.get(control);
                s.mixer = new Mixer(s.plan, s.cue, renderers[out.getRendererIdx()], renderers[in.getRendererIdx()]);
                s.mixer.reportTo(s.status);
            }
            FadePhase phase = s.mixer.update(out, rendererUs);
            if (phase != control.getCrossFadePhase()) s.host.phase.set(control, phase);
            return true;
        } catch (Exception | LinkageError e) {
            fail(control, e);
            return false;
        }
    }

    public static void eligibility(AudioFadeControl control, boolean allowed) {
        if (Settings.enabled && Settings.verbose) MixStatus.eligibility(control, allowed);
    }

    public static void mode(AudioFadeControl control, int nextMode) {
        if (nextMode != 0) {
            reset(control);
            MixStatus.begin(control, Stage.AUTOMATIC);
        } else if (!sessions.containsKey(control)) {
            MixStatus.begin(control, Stage.WAITING);
        }
    }

    public static void reset(AudioFadeControl control) {
        MixStatus.reset(control);
        Session old = sessions.remove(control);
        if (old != null) old.clear();
    }

    private static void fallback(AudioFadeControl control, Stage reason) {
        reset(control);
        MixStatus.begin(control, reason);
    }

    private static void fail(AudioFadeControl control, Throwable e) {
        fallback(control, Stage.FALLBACK);
        Log.w(TAG, "Returning this pair to the player", e);
    }

    private AutoMix() {}
}
