package app.voidhack.extension.applemusic.automix;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.Application;
import android.content.Context;
import android.content.SharedPreferences;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Typeface;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.RadioButton;
import android.widget.RadioGroup;
import android.widget.LinearLayout;
import android.widget.Toast;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;
import android.os.Bundle;
import android.util.Log;

import app.voidhack.extension.applemusic.settings.PatchSettings;
import app.voidhack.extension.applemusic.settings.SettingsSection;
import app.voidhack.extension.applemusic.shared.VocalSeparation;
import ca.saboor.discs.audio.mix.StemMix;

import java.lang.ref.WeakReference;
import java.lang.reflect.Constructor;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.List;

/** An ordinary settings action in the app's Audio group. No additional activity or permission. */
public final class Settings implements Application.ActivityLifecycleCallbacks {
    private static final String TAG = "SabAutoMix";
    private static SharedPreferences prefs;
    private static WeakReference<Activity> current = new WeakReference<>(null);
    static volatile boolean enabled = true;
    static volatile boolean extended = false;
    static volatile boolean duck = true;
    static volatile boolean beatLoops = true;
    static volatile boolean sweep = true;
    static volatile boolean verbose;
    static volatile StemMix.Mode stemMode = StemMix.Mode.OFF;
    static volatile VocalSeparation separation;
    private static StatusOverlay overlay;

    private Settings() {}

    public static void contributeSettings(SettingsSection section) {
        if (prefs == null) return;
        section.addEntry("AutoMix", PatchSettings.label(section.activity, "automix_summary"),
                () -> open(section.activity));
    }

    public static void init(Application application) {
        if (prefs != null) return;
        try {
            prefs = application.getSharedPreferences("ca.saboor.automix", 0);
            enabled = prefs.getBoolean("enabled", true);
            extended = prefs.getBoolean("extended", false);
            duck = prefs.getBoolean("duck", true);
            beatLoops = prefs.getBoolean("beatLoops", true);
            sweep = prefs.getBoolean("sweep", true);
            verbose = prefs.getBoolean("verbose", false);
            separation = VocalSeparation.find();
            if (separation != null) stemMode = StemMix.Mode.parse(prefs.getString("stemMode", null));
            if (enabled && stemMode != StemMix.Mode.OFF && separation.installed(application))
                prepareStems(application, false);
            application.registerActivityLifecycleCallbacks(new Settings());
        } catch (RuntimeException failure) {
            enabled = false;
            Log.w(TAG, "Could not initialize AutoMix settings", failure);
        }
    }

    static boolean canUseStems() {
        VocalSeparation provider = separation;
        return enabled && stemMode != StemMix.Mode.OFF && provider != null && provider.ready() && !provider.manual();
    }

    private static void prepareStems(Context context, boolean notify) {
        Context app = context.getApplicationContext();
        if (separation.ready()) return;
        separation.prepare(app, error -> {
            if (!notify) return;
            Toast.makeText(app, PatchSettings.label(app, error == null ?
                    "automix_stems_ready" : "automix_stems_error"), Toast.LENGTH_LONG).show();
        });
    }

    static String stemLabel(Context context, StemMix.Mode mode) {
        return PatchSettings.label(context, mode == StemMix.Mode.AUTO ? "automix_stems_auto" :
                mode == StemMix.Mode.VOCALS_FIRST ? "automix_stems_vocals" :
                mode == StemMix.Mode.BEAT_FIRST ? "automix_stems_beat" : "automix_stems_off");
    }

    private static Constructor<?> actionConstructor(Class<?> action) throws NoSuchMethodException {
        for (Constructor<?> ctor : action.getDeclaredConstructors()) {
            Class<?>[] types = ctor.getParameterTypes();
            if (types.length == 7 && types[0] == String.class && types[1] == String.class &&
                    types[2] == boolean.class && types[3] == String.class &&
                    types[5].isInterface() && types[6] == int.class) return ctor;
        }
        throw new NoSuchMethodException("Audio setting constructor");
    }

    public static List<?> addRow(List<?> rows) {
        if (rows == null || prefs == null) return rows;
        try {
            Class<?> action = Class.forName("com.apple.android.music.settings2.model.b$b$b");
            Constructor<?> constructor = actionConstructor(action);
            Class<?> callback = constructor.getParameterTypes()[5];
            // Resolve Unit using the host loader. Class.forName on a literal lets R8 inline
            // a reference to the extension compiler's differently named Kotlin singleton.
            Object unit = callback.getClassLoader().loadClass("kotlin.Unit").getField("a").get(null);
            Object click = Proxy.newProxyInstance(callback.getClassLoader(), new Class<?>[]{callback},
                    (self, method, args) -> {
                        switch (method.getName()) {
                            case "hashCode": return System.identityHashCode(self);
                            case "equals": return self == args[0];
                            case "toString": return "AutoMix settings";
                            default:
                                Activity activity = current.get();
                                if (activity != null) activity.runOnUiThread(() -> open(activity));
                                return unit;
                        }
                    });
            Activity activity = current.get();
            String summary = activity == null ? null : PatchSettings.label(activity, "automix_summary");
            Object row = constructor.newInstance("AutoMix", summary,
                    false, null, null, click, 506);
            List<Object> result = new ArrayList<>(rows);
            // The two audio actions before ours are Quality and Crossfade. Spatial Audio is optional.
            int seen = 0;
            int at = rows.size();
            for (int i = 0; i < rows.size(); i++) {
                if (action.isInstance(rows.get(i)) && ++seen == 2) {
                    at = i + 1;
                    break;
                }
            }
            result.add(at, row);
            return result;
        } catch (ReflectiveOperationException | RuntimeException | LinkageError failure) {
            Log.w(TAG, "Could not add the AutoMix row", failure);
            return rows;
        }
    }

    static int dp(Context context, int n) {
        return Math.round(context.getResources().getDisplayMetrics().density * n);
    }

    @SuppressWarnings("deprecation")
    private static Switch option(LinearLayout list, String title, String summary, boolean checked, int accent) {
        Context context = list.getContext();
        Switch toggle = new Switch(context);
        toggle.setText(title);
        toggle.setTextSize(16);
        toggle.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        toggle.setGravity(Gravity.CENTER_VERTICAL);
        toggle.setMinHeight(dp(context, 46));
        toggle.setSwitchPadding(dp(context, 12));
        int[][] states = { {android.R.attr.state_checked}, {} };
        toggle.setThumbTintList(new ColorStateList(states, new int[]{ accent, 0xffaaaaaa }));
        toggle.setTrackTintList(new ColorStateList(states, new int[]{ (accent & 0x00ffffff) | 0x66000000, 0x44888888 }));
        toggle.setChecked(checked);
        list.addView(toggle, ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        TextView note = new TextView(context);
        note.setText(summary);
        note.setTextSize(14);
        note.setTextColor(toggle.getCurrentTextColor());
        note.setAlpha(0.70f);
        note.setPadding(0, 0, 0, dp(context, 12));
        list.addView(note);
        return toggle;
    }

    private static RadioGroup stemOptions(LinearLayout list, StemMix.Mode[] selected, int accent, int textColor) {
        Context context = list.getContext();
        TextView title = new TextView(context);
        title.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        title.setTextSize(16);
        title.setTextColor(textColor);
        title.setText(PatchSettings.label(context, "automix_stems_title"));
        title.setPadding(0, dp(context, 8), 0, dp(context, 4));
        list.addView(title);
        TextView note = new TextView(context);
        note.setTextSize(14);
        note.setTextColor(textColor);
        note.setAlpha(0.70f);
        note.setPadding(0, 0, 0, dp(context, 12));
        RadioGroup options = new RadioGroup(context);
        if (separation == null) {
            note.setText(PatchSettings.label(context, "automix_stems_missing"));
        } else {
            boolean installed = separation.installed(context);
            Runnable describe = () -> {
                String detail = selected[0] == StemMix.Mode.AUTO ? "automix_stems_auto_summary" :
                        selected[0] == StemMix.Mode.VOCALS_FIRST ? "automix_stems_vocals_summary" :
                        selected[0] == StemMix.Mode.BEAT_FIRST ? "automix_stems_beat_summary" : "automix_stems_summary";
                note.setText(PatchSettings.label(context, detail));
                if (selected[0] != StemMix.Mode.OFF) note.append(" " + PatchSettings.label(context, "automix_stems_limits"));
                if (!installed) note.append(" " + PatchSettings.label(context, "automix_stems_download"));
            };
            options.setOrientation(LinearLayout.HORIZONTAL);
            int width = 0;
            for (StemMix.Mode mode : StemMix.Mode.values()) {
                RadioButton item = new RadioButton(context);
                item.setId(View.generateViewId());
                item.setText(stemLabel(context, mode));
                item.setTextSize(14);
                item.setPaddingRelative(dp(context, 1), 0, dp(context, 8), 0);
                item.setMinHeight(dp(context, 48));
                item.setButtonTintList(new ColorStateList(new int[][]{{android.R.attr.state_checked}, {}},
                        new int[]{accent, 0xff999999}));
                item.setTag(mode);
                item.setEnabled(enabled);
                options.addView(item);
                if (mode == selected[0]) options.check(item.getId());
                item.measure(0, 0);
                width += item.getMeasuredWidth();
            }
            final int required = width;
            options.addOnLayoutChangeListener((view, x, y, r, b, ox, oy, or, ob) -> {
                int direction = r - x >= required ? LinearLayout.HORIZONTAL : LinearLayout.VERTICAL;
                if (options.getOrientation() != direction) options.setOrientation(direction);
            });
            options.setOnCheckedChangeListener((group, id) -> {
                View choice = group.findViewById(id);
                if (choice == null) return;
                selected[0] = (StemMix.Mode) choice.getTag();
                describe.run();
            });
            list.addView(options, ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            describe.run();
        }
        list.addView(note);
        return options;
    }

    private static void open(Activity activity) {
        if (activity.isFinishing() || activity.isDestroyed()) return;
        AlertDialog.Builder builder = new AlertDialog.Builder(activity);
        Context context = builder.getContext();
        LinearLayout list = new LinearLayout(context);
        list.setOrientation(LinearLayout.VERTICAL);
        int pad = dp(context, 24);
        list.setPadding(pad, dp(context, 8), pad, 0);
        int accent = Color.rgb(230, 36, 72);
        Switch master = option(list, PatchSettings.label(activity, "automix_enabled"), PatchSettings.label(activity, "automix_enabled_summary"),
                enabled, accent);
        Switch beats = option(list, PatchSettings.label(activity, "automix_loops"),
                PatchSettings.label(activity, "automix_loops_summary"), beatLoops, accent);
        Switch status = option(list, PatchSettings.label(activity, "automix_verbose"),
                PatchSettings.label(activity, "automix_verbose_summary"), verbose, accent);
        StatusText preview = new StatusText(context);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        params.bottomMargin = dp(context, 12);
        list.addView(preview, params);
        Switch filters = option(list, PatchSettings.label(activity, "automix_sweep"),
                PatchSettings.label(activity, "automix_sweep_summary"), sweep, accent);
        Runnable refresh = new Runnable() {
            @Override public void run() {
                preview.removeCallbacks(this);
                boolean show = master.isChecked() && status.isChecked();
                preview.setVisibility(show ? View.VISIBLE : View.GONE);
                if (show) {
                    preview.update(StatusText.Format.FULL, filters.isChecked());
                    preview.postDelayed(this, 250);
                }
            }
        };
        Switch skip = option(list, PatchSettings.label(activity, "automix_skips"), PatchSettings.label(activity, "automix_skips_summary"),
                extended, accent);
        Switch vocals = option(list, PatchSettings.label(activity, "automix_vocals"), PatchSettings.label(activity, "automix_vocals_summary"),
                duck, accent);
        StemMix.Mode[] selected = {stemMode};
        RadioGroup stems = stemOptions(list, selected, accent, vocals.getCurrentTextColor());
        status.setEnabled(enabled);
        status.setOnCheckedChangeListener((button, value) -> refresh.run());
        filters.setEnabled(enabled);
        filters.setOnCheckedChangeListener((button, value) -> refresh.run());
        beats.setEnabled(enabled);
        skip.setEnabled(enabled);
        vocals.setEnabled(enabled);
        master.setOnCheckedChangeListener((button, value) -> {
            status.setEnabled(value);
            refresh.run();
            filters.setEnabled(value);
            beats.setEnabled(value);
            skip.setEnabled(value);
            vocals.setEnabled(value);
            for (int i = 0; i < stems.getChildCount(); i++) stems.getChildAt(i).setEnabled(value);
        });
        ScrollView scroll = new ScrollView(context);
        scroll.addView(list);
        AlertDialog dialog = builder.setTitle("AutoMix").setView(scroll)
                .setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton(android.R.string.ok, (d, which) -> {
                    enabled = master.isChecked();
                    verbose = status.isChecked();
                    beatLoops = beats.isChecked();
                    sweep = filters.isChecked();
                    extended = skip.isChecked();
                    duck = vocals.isChecked();
                    stemMode = selected[0];
                    prefs.edit().putBoolean("enabled", enabled).putBoolean("extended", extended)
                            .putBoolean("duck", duck).putBoolean("beatLoops", beatLoops)
                            .putString("stemMode", stemMode.name())
                            .putBoolean("sweep", sweep).putBoolean("verbose", verbose).apply();
                    if (enabled && stemMode != StemMix.Mode.OFF && separation != null)
                        prepareStems(activity, true);
                    refreshOverlay(current.get());
                }).create();
        dialog.setOnDismissListener(d -> preview.removeCallbacks(refresh));
        preview.setVisibility(View.GONE);
        dialog.show();
        refresh.run();
        dialog.getButton(AlertDialog.BUTTON_NEGATIVE).setTextColor(accent);
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setTextColor(accent);
    }

    private static void refreshOverlay(Activity activity) {
        if (overlay != null) overlay.close();
        overlay = null;
        if (activity == null || !enabled || !verbose) return;
        overlay = new StatusOverlay(activity);
        overlay.run();
    }

    @Override public void onActivityResumed(Activity activity) {
        current = new WeakReference<>(activity);
        refreshOverlay(activity);
    }
    @Override public void onActivityPaused(Activity activity) {
        if (current.get() == activity) {
            current.clear();
            refreshOverlay(null);
        }
    }
    @Override public void onActivityCreated(Activity activity, Bundle state) {}
    @Override public void onActivityStarted(Activity activity) {}
    @Override public void onActivityStopped(Activity activity) {}
    @Override public void onActivitySaveInstanceState(Activity activity, Bundle state) {}
    @Override public void onActivityDestroyed(Activity activity) {}
}
