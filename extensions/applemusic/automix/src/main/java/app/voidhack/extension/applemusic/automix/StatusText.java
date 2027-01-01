package app.voidhack.extension.applemusic.automix;

import android.content.Context;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.TextUtils;
import android.text.style.ForegroundColorSpan;
import android.text.style.StyleSpan;
import android.view.Gravity;
import android.widget.TextView;

import app.voidhack.extension.applemusic.automix.MixStatus.Details;
import app.voidhack.extension.applemusic.automix.MixStatus.Stage;
import app.voidhack.extension.applemusic.settings.PatchSettings;

import java.util.Locale;
import java.util.StringJoiner;

/** Read-only status, shared by the player and the settings dialog. All formatting stays on the UI thread. */
final class StatusText extends TextView {
    enum Format { FULL, MINI, HEADER }

    private static final String DOT = "  ·  ";
    private static final int SPAN = Spanned.SPAN_EXCLUSIVE_EXCLUSIVE;
    private final Locale locale;
    private Stage previous;
    private Details lastDetails;
    private int lastPercent;
    private MixStatus.Stems lastStems;
    private Format lastLayout;
    private boolean lastLoops, lastDuck, lastFloat, lastSweep;

    StatusText(Context context) {
        super(context);
        locale = getResources().getConfiguration().getLocales().get(0);
        int pad = Settings.dp(context, 12);
        setPadding(pad, pad / 2, pad, pad / 2);
        setTextSize(12);
        setGravity(Gravity.CENTER);
        setTextColor(0xffeeeeef);
        setLineSpacing(0, 1.10f);
        setIncludeFontPadding(false);
        GradientDrawable background = new GradientDrawable();
        background.setColor(0xed202024);
        background.setCornerRadius(pad);
        background.setStroke(1, 0x33ffffff);
        setBackground(background);
    }

    private String label(String name) {
        return PatchSettings.label(getContext(), "automix_status_" + name);
    }

    private static String time(long ms) {
        String clock = String.format(Locale.ROOT, "%d:%02d", ms / 60000, ms / 1000 % 60);
        return ms % 1000 == 0 ? clock : clock + String.format(Locale.ROOT, ".%03d", ms % 1000);
    }

    boolean update(Format layout) {
        return update(layout, Settings.sweep);
    }

    boolean update(Format layout, boolean sweep) {
        MixStatus status = MixStatus.current();
        Stage stage = status.stage();
        Details details = stage.detailed() ? status.details : null;
        int percent = stage == Stage.MIXING || stage == Stage.PAUSED ? status.percent : -1;
        MixStatus.Stems stems = percent >= 0 ? status.stems : MixStatus.Stems.OFF;
        boolean separated = stems == MixStatus.Stems.VOCALS || stems == MixStatus.Stems.BEAT;
        boolean loops = percent >= 0 ? !status.skipLoop : Settings.beatLoops &&
                !(Settings.canUseStems() && Settings.stemMode == ca.saboor.discs.audio.mix.StemMix.Mode.BEAT_FIRST);
        boolean useFloat = percent >= 0 && status.floatTempo;
        boolean duck = percent >= 0 || Settings.duck;
        if (stage == previous && details == lastDetails && percent == lastPercent && layout == lastLayout
                && loops == lastLoops && duck == lastDuck && useFloat == lastFloat
                && stems == lastStems && sweep == lastSweep) return false;
        lastStems = stems;
        previous = stage;
        lastDetails = details;
        lastPercent = percent;
        if (lastLayout != layout) {
            lastLayout = layout;
            setMaxLines(layout == Format.HEADER ? 1 : Integer.MAX_VALUE);
            setEllipsize(layout == Format.HEADER ? TextUtils.TruncateAt.END : null);
        }
        lastLoops = loops;
        lastDuck = duck;
        lastFloat = useFloat;
        lastSweep = sweep;

        SpannableStringBuilder text = new SpannableStringBuilder("AutoMix");
        text.setSpan(new ForegroundColorSpan(0xffff8194), 0, text.length(), SPAN);
        text.append(DOT).append(label(stage.name().toLowerCase(Locale.ROOT)));
        if (percent >= 0) text.append(" ").append(String.valueOf(percent)).append("%");
        if (stems != MixStatus.Stems.OFF) {
            text.append(DOT).append(label("stems_" + stems.name().toLowerCase(Locale.ROOT)));
        }
        if (details != null) {
            text.append(DOT).append(String.format(locale, label("duration"), details.durationMs / 1000.0));
            if (loops && details.loopBeats > 0) {
                text.append(DOT).append(String.format(locale, label("loop"), details.loopBeats));
            }
        }
        text.setSpan(new StyleSpan(Typeface.BOLD), 0, text.length(), SPAN);
        text.setSpan(new ForegroundColorSpan(Color.WHITE), "AutoMix".length(), text.length(), SPAN);
        if (layout != Format.HEADER && stage.stock()) text.append("\n").append(label("stock"));
        if (details != null && layout != Format.HEADER) {
            if (layout == Format.FULL) {
                StringJoiner effects = new StringJoiner(DOT);
                if (details.ramp && useFloat) text.append("\n").append(label("ramp_float"));
                else if (details.ramp) effects.add(label("ramp"));
                if (!separated) {
                    if (details.stereo && sweep) effects.add(label("sweep"));
                    if (details.stereo) effects.add(label("bass"));
                    if (duck && details.duck) effects.add(label("duck"));
                }
                if (effects.length() != 0) text.append("\n").append(effects.toString());
            }
            text.append("\n").append(String.format(locale, label("timing"), time(details.startMs), time(details.cueMs)));
        }
        setText(text);
        return true;
    }
}
