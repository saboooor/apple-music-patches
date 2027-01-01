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
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;
import android.os.Bundle;
import android.util.Log;

import app.voidhack.extension.applemusic.settings.PatchSettings;
import app.voidhack.extension.applemusic.settings.SettingsSection;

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
            application.registerActivityLifecycleCallbacks(new Settings());
        } catch (RuntimeException failure) {
            enabled = false;
            Log.w(TAG, "Could not initialize AutoMix settings", failure);
        }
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
                    prefs.edit().putBoolean("enabled", enabled).putBoolean("extended", extended)
                            .putBoolean("duck", duck).putBoolean("beatLoops", beatLoops)
                            .putBoolean("sweep", sweep).putBoolean("verbose", verbose).apply();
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
