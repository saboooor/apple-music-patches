package ca.saboor.test.automix;

import android.app.Activity;
import android.app.Instrumentation;
import android.content.Intent;
import android.os.Bundle;
import android.util.Log;
import android.view.accessibility.AccessibilityNodeInfo;

import java.lang.reflect.*;
import java.nio.*;
import java.util.*;

/**
 * Isolated emulator fixture with synthetic data, real codec renderers and a controlled queue.
 */
public class Probe extends Instrumentation {
    static final String APP = "com.apple.android.music.";
    static final String EXT = "app.voidhack.extension.applemusic.automix.";
    static final String AUDIO = "com.google.android.exoplayer2.audio.";
    static final String META = APP + "mediaapi.models.";
    ClassLoader loader;
    Activity activity;
    Object settingsAction;
    boolean originalVerbose;
    StringBuilder checks = new StringBuilder();

    public void onCreate(Bundle args) {
        super.onCreate(args);
        start();
    }

    Class<?> type(String name) throws Exception {
        return Class.forName(name, true, loader);
    }

    void ok(boolean condition, String msg) {
        if (!condition) throw new AssertionError(msg);
        checks.append("PASS ").append(msg).append("\n");
    }

    Method method(Class<?> cls, String name, Class<?>... types) throws Exception {
        Method m = cls.getDeclaredMethod(name, types);
        m.setAccessible(true);
        return m;
    }

    Object get(Object object, String name) throws Exception {
        Field f = object.getClass().getDeclaredField(name);
        f.setAccessible(true);
        return f.get(object);
    }

    Object track(int tempo, boolean lead) throws Exception {
        String attrs = META + "audioanalysis.attributes.";
        Class<?> attributes = type(META + "internals.Attributes");
        Object data = attributes.newInstance();
        Class<?> analysis = type(META + "AudioAnalysis");
        Object item = analysis.newInstance();
        Class<?> beatsType = type(attrs + "Beats");
        Object grid = beatsType.newInstance();
        Integer[] pulse = new Integer[3 * tempo];
        Integer[] down = new Integer[pulse.length / 4];
        for (int i = 0; i < pulse.length; i++)
            pulse[i] = (int) Math.round(i * 60000.0 / tempo) + (lead ? 0 : 225);
        for (int i = 0; i < down.length; i++) down[i] = pulse[i * 4];
        beatsType.getMethod("setBeatsInMilliseconds", Integer[].class).invoke(grid, (Object) pulse);
        beatsType.getMethod("setBarsInMilliseconds", Integer[].class).invoke(grid, (Object) down);
        attributes.getMethod("setBeats", beatsType).invoke(data, grid);
        Class<?> bpm = type(attrs + "BPM");
        Object pace = bpm.newInstance();
        bpm.getMethod("setMain", Double.class).invoke(pace, (double) tempo);
        attributes.getMethod("setBpm", bpm).invoke(data, pace);
        analysis.getMethod("setAttributes", attributes).invoke(item, data);
        analyses[lead ? 0 : 1] = item;
        Object t =
                method(type(EXT + "Track"), "from", analysis, long.class, boolean.class)
                        .invoke(null, item, 180000L, lead);
        ok(t != null, "real Apple analysis model at " + tempo + " BPM");
        return t;
    }

    Object plan, cue, beatLoop;

    void metadata() throws Exception {
        Class<?> track = type(EXT + "Track");
        plan =
                method(type(EXT + "Planner"), "choose", track, track, boolean.class)
                        .invoke(null, track(120, true), track(128, false), false);
        ok(plan != null && ((Long) get(plan, "durationMs")) == 8000L, "8 second transition");
        cue = method(plan.getClass(), "buffered", long.class).invoke(plan, 12000L);
        ok(Math.abs((Double) get(cue, "speed") - .9375) < .001, "120 to 128 BPM");
        beatLoop = get(cue, "loop");
        ok(beatLoop != null && (Integer) get(beatLoop, "beats") == 2, "two-beat loop on a clean match");
        Class<?> control =
                Class.forName(APP + "playback.player.PlayerAudioFadeControl", false, loader);
        Class<?> host = type(EXT + "AutoMix$Host");
        Constructor<?> ctor = host.getDeclaredConstructor(Class.class);
        ctor.setAccessible(true);
        ok(ctor.newInstance(control) != null, "runtime fade controller fields");
    }

    void audio() throws Exception {
        Class<?> processor = type(AUDIO + "AudioProcessor");
        Class<?> format = type(AUDIO + "AudioProcessor$AudioFormat");
        Class<?> sink = type(AUDIO + "DefaultAudioSink");
        Object empty = Array.newInstance(processor, 0);
        Object player =
                sink.getConstructor(
                                type(AUDIO + "AudioCapabilities"),
                                empty.getClass(),
                                boolean.class,
                                boolean.class)
                        .newInstance(null, empty, false, false);
        for (int enc : new int[] {2, 4}) {
            Object[] chain =
                    (Object[])
                            get(
                                    player,
                                    enc == 2
                                            ? "toIntPcmAvailableAudioProcessors"
                                            : "toFloatPcmAvailableAudioProcessors");
            Object last = chain[chain.length - 1];
            ok(last.getClass().getName().equals(EXT + "BlendProcessor"), "real sink chain " + enc);
            Object f =
                    format.getConstructor(int.class, int.class, int.class)
                            .newInstance(48000, 2, enc);
            Object res = processor.getMethod("configure", format).invoke(last, f);
            ok(res == f, "native configure " + enc);
            processor.getMethod("flush").invoke(last);
            int size = 960 * enc * 2;
            ByteBuffer b = ByteBuffer.allocateDirect(size).order(ByteOrder.nativeOrder());
            for (int i = 0; i < 960; i++)
                for (int ch = 0; ch < 2; ch++)
                    if (enc == 2) b.putShort((short) 12000);
                    else b.putFloat(0.4f);
            b.flip();
            processor.getMethod("queueInput", ByteBuffer.class).invoke(last, b.asReadOnlyBuffer());
            ByteBuffer out = (ByteBuffer) processor.getMethod("getOutput").invoke(last);
            ok(b.equals(out), "bit-exact idle PCM " + enc);
            Object bus = get(last, "bus");
            Field sh = bus.getClass().getDeclaredField("shape");
            sh.setAccessible(true);
            sh.set(
                    bus,
                    method(
                                    type(EXT + "StereoBlend$Shape"),
                                    "at",
                                    double.class,
                                    boolean.class,
                                    double.class)
                            .invoke(null, .12, true, 1.0));
            processor.getMethod("queueInput", ByteBuffer.class).invoke(last, b.asReadOnlyBuffer());
            out = (ByteBuffer) processor.getMethod("getOutput").invoke(last);
            ok(out.remaining() == size && !b.equals(out), "active PCM processing " + enc);
            // A flat EQ isolates the loop on the actual processor chain. Run past the
            // release boundary to prove the live input resumes without inserting frames.
            Object shaped = method(type(EXT + "StereoBlend$Shape"), "at", double.class,
                    boolean.class, double.class, beatLoop.getClass()).invoke(null, .12, false, 0.0, beatLoop);
            sh.set(bus, shaped);
            int n = (int) Math.round(48 * (Double) get(beatLoop, "phraseMs"));
            int count = 3 * n + 1024;
            ByteBuffer input = ByteBuffer.allocateDirect(2 * enc * count).order(ByteOrder.nativeOrder());
            for (int i = 0; i < count; i++) {
                float value = i < n ? .375f : .0625f;
                if (enc == 2) input.putShort((short) (value * 32768)).putShort((short) (-value * 16384));
                else input.putFloat(value).putFloat(-value / 2);
            }
            input.flip();
            processor.getMethod("queueInput", ByteBuffer.class).invoke(last, input.asReadOnlyBuffer());
            out = ((ByteBuffer) processor.getMethod("getOutput").invoke(last)).order(ByteOrder.nativeOrder());
            ok(out.remaining() == input.remaining(), "loop preserves duration " + enc);
            for (int repeat = 1; repeat <= 3; repeat++) {
                int index = 2 * enc * (repeat * n + 800);
                float l = enc == 2 ? out.getShort(index) / 32768f : out.getFloat(index);
                float r = enc == 2 ? out.getShort(index + 2) / 32768f : out.getFloat(index + 4);
                float expected = repeat < 3 ? .375f : .0625f;
                ok(Math.abs(l - expected) < .0001 && Math.abs(r + expected / 2) < .0001,
                        (repeat < 3 ? "stereo loop repeat " + repeat : "resume live audio") + " PCM " + enc);
            }
            processor.getMethod("reset").invoke(last);
        }
    }

    void click(String contains) throws Exception {
        long deadline = android.os.SystemClock.uptimeMillis() + 5000;
        while (android.os.SystemClock.uptimeMillis() < deadline) {
            getUiAutomation().waitForIdle(180, 5000);
            AccessibilityNodeInfo root = getUiAutomation().getRootInActiveWindow();
            if (root == null) continue;
            for (AccessibilityNodeInfo item : root.findAccessibilityNodeInfosByText(contains)) {
                while (item != null && !item.isClickable()) item = item.getParent();
                if (item != null && item.performAction(AccessibilityNodeInfo.ACTION_CLICK)) {
                    waitForIdleSync();
                    getUiAutomation().waitForIdle(200, 5000);
                    return;
                }
            }
        }
        throw new AssertionError("Could not click " + contains);
    }

    void forkSettings(Activity activity) throws Exception {
        String ext = "app.voidhack.extension.applemusic.settings.";
        Class<?> patchSettings = type(ext + "PatchSettings");
        ok((boolean) patchSettings.getMethod("autoMix").invoke(null), "AutoMix settings flag");
        try (java.io.InputStream input =
                activity.getAssets().open("voidhack/licenses/Discs-MIT.txt")) {
            ok(input.read() == 'M', "Discs license included");
        }
        try (Scanner info = new Scanner(activity.getAssets().open("voidhack/diagnostics/build-info.json"))) {
            ok(info.useDelimiter("\\A").next().contains("\"AutoMix\""), "diagnostics record AutoMix");
        }
        android.content.res.Configuration ja =
                new android.content.res.Configuration(activity.getResources().getConfiguration());
        ja.setLocale(Locale.JAPAN);
        android.content.Context context = activity.createConfigurationContext(ja);
        ok("AutoMix を有効にする".equals(patchSettings
                .getMethod("label", android.content.Context.class, String.class)
                .invoke(null, context, "automix_enabled")), "Japanese AutoMix settings");
        ok("詳細表示モード".equals(patchSettings
                .getMethod("label", android.content.Context.class, String.class)
                .invoke(null, context, "automix_verbose")), "Japanese verbose mode");
        Constructor<?> page = type(ext + "PatchSettings$Page")
                .getDeclaredConstructor(Activity.class, String.class, List.class);
        page.setAccessible(true);
        Object[] result = new Object[1];
        runOnMainSync(() -> {
            try {
                result[0] = page.newInstance(activity, null, Collections.emptyList());
            } catch (ReflectiveOperationException e) {
                result[0] = e;
            }
        });
        if (result[0] instanceof Exception) throw (Exception) result[0];
        android.app.Dialog dialog = (android.app.Dialog) result[0].getClass().getField("dialog").get(result[0]);
        waitForIdleSync();
        click("Beat matching for Automatic crossfade");
        AccessibilityNodeInfo root = getUiAutomation().getRootInActiveWindow();
        ok(root != null && !root.findAccessibilityNodeInfosByText("Enable AutoMix").isEmpty(),
                "fork settings open the same dialog");
        click("Cancel");
        runOnMainSync(dialog::dismiss);
    }

    void settings() throws Exception {
        Intent intent =
                new Intent().setClassName("com.apple.android.music", APP + "common.MainActivity");
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        activity = startActivitySync(intent);
        waitForIdleSync();
        ok(activity != null, "MainActivity");
        forkSettings(activity);
        Class<?> settings = type(EXT + "Settings");
        List<?> rows =
                (List<?>)
                        settings.getMethod("addRow", List.class)
                                .invoke(null, Collections.emptyList());
        ok(rows.size() == 1 && "AutoMix".equals(get(rows.get(0), "b")), "native AutoMix row");
        Object action = settingsAction = get(rows.get(0), "j");
        Object unit = action.getClass().getMethod("invoke").invoke(action);
        ok(unit != null, "tap callback");
        waitForIdleSync();
        getUiAutomation().waitForIdle(380, 5000);
        AccessibilityNodeInfo root = getUiAutomation().getRootInActiveWindow();
        ok(
                root != null && !root.findAccessibilityNodeInfosByText("Enable AutoMix").isEmpty(),
                "visible settings dialog");
        android.content.SharedPreferences prefs =
                getTargetContext().getSharedPreferences("ca.saboor.automix", 0);
        originalVerbose = prefs.getBoolean("verbose", false);
        click("Verbose mode");
        click("Cancel");
        ok(prefs.getBoolean("verbose", false) == originalVerbose, "cancel preserves verbose mode");
        openSettings();
        boolean loops = prefs.getBoolean("beatLoops", true);
        click("Beat looping");
        click("Cancel");
        ok(prefs.getBoolean("beatLoops", true) == loops, "cancel preserves loop setting");
        action.getClass().getMethod("invoke").invoke(action);
        click("Beat looping");
        click("OK");
        ok(prefs.getBoolean("beatLoops", true) != loops, "save beat loop toggle");
        action.getClass().getMethod("invoke").invoke(action);
        click("Beat looping");
        click("OK");
        ok(prefs.getBoolean("beatLoops", !loops) == loops, "restore beat loop setting");
        action.getClass().getMethod("invoke").invoke(action);
        if (prefs.getBoolean("extended", false)) {
            click("Longer skips");
            click("OK");
            action.getClass().getMethod("invoke").invoke(action);
        }
        click("Longer skips");
        click("Cancel");
        ok(!prefs.getBoolean("extended", false), "cancel preserves preferences");
        action.getClass().getMethod("invoke").invoke(action);
        click("Longer skips");
        click("OK");
        ok(prefs.getBoolean("extended", false), "save extended transitions");
        action.getClass().getMethod("invoke").invoke(action);
        click("Longer skips");
        click("OK");
        ok(!prefs.getBoolean("extended", true), "turn extended transitions off again");
        if (!originalVerbose) toggleVerbose();
        ok(prefs.getBoolean("verbose", false), "verbose mode saved");
    }

    void openSettings() throws Exception {
        settingsAction.getClass().getMethod("invoke").invoke(settingsAction);
        waitForIdleSync();
        getUiAutomation().waitForIdle(320, 5000);
    }

    void toggleVerbose() throws Exception {
        openSettings();
        click("Verbose mode");
        click("OK");
    }

    Object status(String expected) throws Exception {
        Class<?> status = type(EXT + "MixStatus");
        Object report = method(status, "current").invoke(null);
        Object stage = method(status, "stage").invoke(report);
        ok(expected.equals(stage.toString()), "AutoMix status " + expected + " (got " + stage + ")");
        return report;
    }

    void readyPreview() throws Exception {
        openSettings();
        AccessibilityNodeInfo window = getUiAutomation().getRootInActiveWindow();
        for (String text : new String[]{"Ready", "8.0 s", "2-beat loop", "2:52", "0:00.225", "Bass swap"}) {
            ok(window != null && !window.findAccessibilityNodeInfosByText(text).isEmpty(), "ready detail " + text);
        }
        try (java.io.FileOutputStream output = new java.io.FileOutputStream(
                new java.io.File(getTargetContext().getExternalCacheDir(), "automix-screen.png"))) {
            getUiAutomation().takeScreenshot().compress(android.graphics.Bitmap.CompressFormat.PNG, 100, output);
        }
        click("Cancel");
    }

    static final String EX = "com.google.android.exoplayer2.";
    Object[] analyses = new Object[2];

    Object dummy(Class<?> t) {
        if (t == int.class) return 0;
        if (t == long.class) return 0L;
        if (t == boolean.class) return false;
        if (t == float.class) return 0f;
        if (t == double.class) return 0d;
        return null;
    }

    Object wrap(String name, InvocationHandler handler) throws Exception {
        return Proxy.newProxyInstance(loader, new Class<?>[] {type(name)}, handler);
    }

    void put(Object o, String name, Object value) throws Exception {
        Field f = o.getClass().getDeclaredField(name);
        f.setAccessible(true);
        f.set(o, value);
    }

    long seekPosition = -1;

    Object period(int index) throws Exception {
        return period(index, index == 0 ? 0L : 180_000_000L);
    }

    Object period(int index, long offsetUs) throws Exception {
        Object sample =
                wrap(
                        EX + "source.MediaPeriod",
                        (p, m, a) -> {
                            if (m.getName().equals("seekToUs")) {
                                seekPosition = (Long) a[0];
                                return a[0];
                            }
                            if (m.getName().equals("getBufferedPositionUs")) return 15_000_000L;
                            return dummy(m.getReturnType());
                        });
        Object source =
                wrap(
                        EX + "source.MediaSource",
                        (p, m, a) ->
                                m.getName().equals("createPeriod")
                                        ? sample
                                        : dummy(m.getReturnType()));
        Object id =
                type(EX + "source.MediaSource$MediaPeriodId")
                        .getConstructor(Object.class)
                        .newInstance(Long.valueOf(index + 11));
        Object info =
                type(EX + "MediaPeriodInfo")
                        .getConstructors()[0]
                        .newInstance(
                                id,
                                0L,
                                Long.MIN_VALUE + 1,
                                Long.MIN_VALUE + 1,
                                180_000_000L,
                                true,
                                false);
        Object caps = Array.newInstance(type(EX + "RendererCapabilities"), 0);
        Object result =
                type(EX + "trackselection.TrackSelectorResult")
                        .getConstructors()[0]
                        .newInstance(
                                Array.newInstance(type(EX + "RendererConfiguration"), 0),
                                Array.newInstance(type(EX + "trackselection.TrackSelection"), 0),
                                null);
        Class<?> cls = type(EX + "MediaPeriodHolder");
        Object o =
                cls.getConstructors()[0].newInstance(
                        caps, offsetUs, null, null, source, info, result);
        put(o, "prepared", true);
        put(o, "hasEnabledTracks", true);
        cls.getMethod("setRendererIdx", int.class).invoke(o, index);
        return o;
    }

    float[] gains = new float[] {-1, -1};
    float[] speeds = new float[] {1, 1};
    long now;

    Object renderer(int index) throws Exception {
        Class<?> params = type(EX + "PlaybackParameters");
        Object clock =
                wrap(
                        EX + "util.MediaClock",
                        (p, m, a) -> {
                            switch (m.getName()) {
                                case "getPositionUs":
                                    return now;
                                case "getPlaybackParameters":
                                    return params.getConstructor(
                                                    float.class, float.class, boolean.class)
                                            .newInstance(speeds[index], 1f, false);
                                case "setPlaybackParameters":
                                    speeds[index] = (Float) get(a[0], "speed");
                                    return null;
                                default:
                                    return dummy(m.getReturnType());
                            }
                        });
        return wrap(
                EX + "Renderer",
                (p, m, a) -> {
                    switch (m.getName()) {
                        case "getMediaClock":
                            return clock;
                        case "handleMessage":
                            if ((Integer) a[0] == 2) gains[index] = (Float) a[1];
                            return null;
                        case "getState":
                            return 2;
                        case "isReady":
                            return true;
                        default:
                            return dummy(m.getReturnType());
                    }
                });
    }

    void controller() throws Exception {
        String player = APP + "playback.player.";
        String model = APP + "playback.model.";
        Class<?> item = type(model + "PlayerMediaItem");
        Object[] songs = new Object[2];
        for (int j = 0; j < 2; j++) {
            int i = j;
            songs[j] =
                    wrap(
                            item.getName(),
                            (p, m, a) -> {
                                switch (m.getName()) {
                                    case "getDuration":
                                        return 180_000L;
                                    case "getType":
                                        return 1;
                                    case "getSubscriptionStoreId":
                                        return "fixture" + i;
                                    case "getTitle":
                                        return "Test " + i;
                                    default:
                                        return dummy(m.getReturnType());
                                }
                            });
        }
        Object[] queue = new Object[2];
        for (int j = 0; j < 2; j++) {
            int i = j;
            queue[i] =
                    wrap(
                            model + "PlayerQueueItem",
                            (p, m, a) ->
                                    m.getName().equals("getItem")
                                            ? songs[i]
                                            : dummy(m.getReturnType()));
        }
        int[] repeat = {0};
        Object media =
                wrap(
                        player + "MediaPlayer",
                        (p, m, a) -> {
                            switch (m.getName()) {
                                case "getRepeatMode":
                                    return repeat[0];
                                case "getQueueItemIndex":
                                    return (int) ((Long) a[0] - 11);
                                case "getQueueItemAtIndex":
                                    return queue[(Integer) a[0]];
                                default:
                                    return dummy(m.getReturnType());
                            }
                        });
        Object context =
                wrap(
                        player + "MediaPlayerContext",
                        (p, m, a) ->
                                m.getName().equals("getCrossFadeDuration")
                                        ? 5000
                                        : dummy(m.getReturnType()));
        Object renderers = Array.newInstance(type(EX + "Renderer"), 2);
        Array.set(renderers, 0, renderer(0));
        Array.set(renderers, 1, renderer(1));
        Class<?> host = type(player + "PlayerAudioFadeControl");
        Object ctrl =
                host.getConstructor(
                                media.getClass().getInterfaces()[0],
                                context.getClass().getInterfaces()[0],
                                renderers.getClass())
                        .newInstance(media, context, renderers);
        host.getMethod("setCrossFadeState", int.class).invoke(ctrl, 0);
        Class<?> holder = type(EX + "MediaPeriodHolder");
        Object out = period(0), in = period(1);
        holder.getMethod("setNext", holder).invoke(out, in);
        holder.getMethod("setPrevious", holder).invoke(in, out);
        Class<?> ext = type(EXT + "AutoMix");
        Class<?> control = type(EX + "AudioFadeControl");
        ext.getMethod("begin", control, item, item).invoke(null, ctrl, songs[0], songs[1]);
        status("ANALYZING");
        for (Object analysis : analyses) {
            Object built =
                    method(host, "prepareFeature", type(META + "AudioAnalysis"), long.class)
                            .invoke(ctrl, analysis, 180_000L);
            ok(built != null, "host prepares feature");
        }
        status("PREPARING");
        put(ctrl, "transitionDataAvailable", true);
        put(ctrl, "isComputeTransitionJobExecuted", true);
        // A queued duplicate job runs after the host marks the original feature pair complete.
        method(host, "setComposerTransition", item, item).invoke(ctrl, songs[0], songs[1]);
        Method act = host.getMethod("maybeStartCrossFading", holder, holder, long.class);
        repeat[0] = 1;
        ok(!(Boolean) act.invoke(ctrl, out, in, 171_975_000L), "host excludes repeat one");
        status("INELIGIBLE");
        repeat[0] = 0;
        ok(
                !(Boolean) act.invoke(ctrl, out, in, 171_985_000L),
                "controller waits for outgoing downbeat");
        status("READY");
        readyPreview();
        ok((Boolean) act.invoke(ctrl, out, in, 172_010_000L), "host enters AutoMix");
        status("STARTING");
        ok(seekPosition == 225_000L, "buffered intro cue");
        host.getMethod("prepareForCrossFade", holder, holder).invoke(ctrl, out, in);
        Method fade = host.getMethod("doCrossFade", holder, holder, long.class);
        for (int elapsed = 0; elapsed <= 8000; elapsed += 20) {
            now = 172_000_000L + elapsed * 1000L;
            fade.invoke(ctrl, out, in, now);
            if (elapsed == 0) ok(Math.abs(speeds[1] - .9375f) < .001, "renderer time stretch");
            if (elapsed == 4000) {
                ok((Integer) get(status("MIXING"), "percent") == 50, "live status follows media time");
                ok(
                        Math.abs(gains[0] - .7071) < .002 && Math.abs(gains[1] - .7071) < .002,
                        "controller equal power midpoint");
                ok(get(ctrl, "fadePhase").toString().equals("FADE_IN"), "dominance handoff");
            }
        }
        ok(
                gains[0] == 0f && gains[1] == 1f && speeds[0] == 1f && speeds[1] == 1f,
                "controller finishes and restores both speeds");
        ok(get(ctrl, "fadePhase").toString().equals("COMPLETED"), "end of overlap");
        status("FINISHED");
        host.getMethod("reset").invoke(ctrl);
        ok(get(ctrl, "fadePhase").toString().equals("IDLE"), "reset");
        status("WAITING");
        if (!originalVerbose) toggleVerbose();
        ok(getTargetContext().getSharedPreferences("ca.saboor.automix", 0)
                .getBoolean("verbose", false) == originalVerbose, "restore verbose mode");
    }

    Object createRenderer() throws Exception {
        Class<?> selector = type(EX + "mediacodec.MediaCodecSelector");
        return type(AUDIO + "MediaCodecAudioRenderer")
                .getConstructor(android.content.Context.class, selector)
                .newInstance(getTargetContext(), selector.getField("DEFAULT").get(null));
    }

    Object prepareProcessor(Object renderer) throws Exception {
        Object sink = get(renderer, "audioSink");
        Object[] chain = (Object[]) get(sink, "toIntPcmAvailableAudioProcessors");
        Object processor = chain[chain.length - 1];
        Class<?> format = type(AUDIO + "AudioProcessor$AudioFormat");
        Object pcm = format.getConstructor(int.class, int.class, int.class).newInstance(48000, 2, 2);
        Class<?> api = type(AUDIO + "AudioProcessor");
        api.getMethod("configure", format).invoke(processor, pcm);
        api.getMethod("flush").invoke(processor);
        return processor;
    }

    // Only the captured phrase is loud. The two repeats must stay loud while the live
    // input is quiet. Disregard the brief crossfade when measuring the return to live PCM.
    void checkPhrase(Object processor, int frames, int pass) throws Exception {
        Class<?> api = type(AUDIO + "AudioProcessor");
        ByteBuffer pcm = ByteBuffer.allocateDirect(frames * 4).order(ByteOrder.nativeOrder());
        for (int i = 0; i < frames; i++) {
            short s = (short) (Math.sin(.24 * i) * (pass == 0 ? 18000 : 1000));
            pcm.putShort(s).putShort((short) -s);
        }
        pcm.flip();
        api.getMethod("queueInput", ByteBuffer.class).invoke(processor, pcm);
        ByteBuffer result = (ByteBuffer) api.getMethod("getOutput").invoke(processor);
        ok(result.remaining() == frames * 4, "renderer preserves stereo frame count, pass " + pass);
        result.order(ByteOrder.nativeOrder());
        result.position(480 * 4);
        int peak = 0;
        while (result.hasRemaining()) peak = Math.max(peak, Math.abs((int) result.getShort()));
        ok(pass == 3 ? peak < 1800 : peak > 8000, "renderer output level, pass " + pass);
    }

    // Move the test period so the idle renderer clock reaches the requested point.
    Object step(Object mixer, Object clock, long timeUs) throws Exception {
        long position = (Long) type(EX + "util.MediaClock").getMethod("getPositionUs").invoke(clock);
        Object holder = period(0, position - timeUs);
        return method(mixer.getClass(), "update", holder.getClass(), long.class)
                .invoke(mixer, holder, timeUs);
    }

    // Use two actual codec renderers with their own default sinks, without opening a track.
    void renderers() throws Exception {
        Class<?> renderer = type(EX + "Renderer");
        Object a = createRenderer(), b = createRenderer();
        Object ac = prepareProcessor(a), bc = prepareProcessor(b);
        Method find = method(type(EXT + "BlendProcessor"), "forRenderer", renderer);
        Object busA = find.invoke(null, a), busB = find.invoke(null, b);
        ok(busA != null && busA == get(ac, "bus"), "renderer resolves outgoing processor");
        ok(busB != null && busB == get(bc, "bus") && busB != busA,
                "renderer resolves separate incoming processor");
        Object clock = renderer.getMethod("getMediaClock").invoke(a);
        Class<?> clockType = type(EX + "util.MediaClock");
        Method parameters = clockType.getMethod("getPlaybackParameters");
        ok((Float) get(parameters.invoke(clock), "speed") == 1f, "renderer starts at normal speed");

        Class<?> mixerType = type(EXT + "Mixer");
        Constructor<?> constructor =
                mixerType.getDeclaredConstructor(plan.getClass(), cue.getClass(), renderer, renderer);
        constructor.setAccessible(true);
        Object mixer = constructor.newInstance(plan, cue, a, b);
        long start = ((Long) get(plan, "startMs")) * 1000L;
        long capture = (Long) get(beatLoop, "captureAtMs");
        long duration = (Long) get(plan, "durationMs");
        double phraseMs = (Double) get(beatLoop, "phraseMs");
        int frames = (int) Math.round(phraseMs * 48);
        step(mixer, clock, start);
        step(mixer, clock, start + 1000L * (capture - 20));
        ok(get(get(busA, "shape"), "loop") == null, "no early loop on decoder");
        double speed = (Float) get(parameters.invoke(clock), "speed");
        ok(Math.abs(speed - Math.sqrt(1 / .9375)) < .002, "renderer accepts matched tempo");
        for (int pass = 0; pass <= 3; pass++) {
            long elapsed = capture + Math.round(pass * phraseMs);
            step(mixer, clock, start + 1000L * elapsed);
            Object out = get(busA, "shape"), in = get(busB, "shape");
            ok(get(out, "loop") == beatLoop && get(in, "loop") == null,
                    "outgoing-only loop at " + elapsed + " ms");
            checkPhrase(ac, pass == 3 ? 960 : frames, pass);
        }
        Object phase = step(mixer, clock, start + 1000L * duration);
        ok(phase.toString().equals("COMPLETED") && get(get(busA, "shape"), "loop") == null,
                "renderer clears the loop");
        ok((Float) get(parameters.invoke(clock), "speed") == 1f, "renderer restores normal speed");

        Field enabled = type(EXT + "Settings").getDeclaredField("beatLoops");
        enabled.setAccessible(true);
        boolean saved = enabled.getBoolean(null);
        try {
            enabled.setBoolean(null, false);
            Object off = constructor.newInstance(plan, cue, a, b);
            step(off, clock, start + 1000L * capture);
            ok(get(get(busA, "shape"), "loop") == null, "disabled switch suppresses loop");
            method(mixerType, "restore").invoke(off);
        } finally {
            enabled.setBoolean(null, saved);
        }
    }

    public void onStart() {
        Bundle out = new Bundle();
        try {
            loader = getTargetContext().getClassLoader();
            metadata();
            audio();
            renderers();
            settings();
            controller();
            out.putString("stream", "\n" + checks + "FINISHED\n");
            finish(-1, out);
        } catch (Throwable t) {
            out.putString("stream", "\n" + checks + "FAILED\n" + Log.getStackTraceString(t));
            finish(0, out);
        }
    }
}
