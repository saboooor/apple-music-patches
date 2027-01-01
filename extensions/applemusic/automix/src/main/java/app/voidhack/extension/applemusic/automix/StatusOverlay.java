package app.voidhack.extension.applemusic.automix;

import android.app.Activity;
import android.graphics.Rect;
import android.view.View;
import android.view.View.MeasureSpec;
import android.view.ViewGroup;
import android.view.WindowInsets;

/** Main-thread only. The coordinator overlay follows the player without participating in hit testing. */
final class StatusOverlay implements Runnable {
    private final View decor;
    private final StatusText label;
    private final int player, mini, content, pages, artwork, header, margin;
    private final Rect bounds = new Rect(), frame = new Rect();
    private final int[] origin = new int[2];
    private ViewGroup attached;
    private int measuredWidth;

    StatusOverlay(Activity activity) {
        decor = activity.getWindow().getDecorView();
        label = new StatusText(activity);
        margin = Settings.dp(activity, 8);
        player = id("player_coordinator");
        mini = id("mini_player");
        content = id("mini_player_content");
        pages = id("player_fragments_host");
        artwork = id("artwork_container");
        header = id("current_player_item");
    }

    private int id(String name) {
        return decor.getResources().getIdentifier(name, "id", decor.getContext().getPackageName());
    }

    private static boolean visible(View view) {
        return view != null && view.isShown() && view.getAlpha() >= .99f && view.getTransitionAlpha() >= .99f;
    }

    // Fragments can stay attached after switching pages. Do not anchor to their hidden copies.
    private static View activePage(View host) {
        if (!(host instanceof ViewGroup group)) return null;
        View page = null;
        for (int i = 0; i < group.getChildCount(); i++) {
            View child = group.getChildAt(i);
            if (!(child instanceof ViewGroup) || !child.isShown() || child.getAlpha() <= .01f) continue;
            if (page != null || !visible(child)) return null;
            page = child;
        }
        return page;
    }

    @Override public void run() {
        if (!position()) detach();
        decor.postDelayed(this, 250);
    }

    void close() {
        decor.removeCallbacks(this);
        detach();
    }

    private void detach() {
        if (attached != null) attached.getOverlay().remove(label);
        attached = null;
    }

    private boolean position() {
        if (!decor.hasWindowFocus()) return false;
        View root = decor.findViewById(player);
        if (!(root instanceof ViewGroup parent) || !visible(parent) || !parent.getGlobalVisibleRect(frame)) return false;
        View bar = parent.findViewById(mini);
        View host = parent.findViewById(pages);
        boolean collapsed = visible(bar);
        if (collapsed == visible(host)) return false;
        View page = collapsed ? bar : activePage(host);
        if (page == null) return false;
        View anchor = page.findViewById(collapsed ? content : artwork);
        boolean above = collapsed || !visible(anchor);
        if (!collapsed && above) anchor = page.findViewById(header);
        if (!visible(anchor) || !anchor.getGlobalVisibleRect(bounds) || !bounds.intersect(frame)) return false;

        int width = Math.min(bounds.width() - 2 * margin, Settings.dp(label.getContext(), 440));
        if (width < 12 * margin) return false;
        StatusText.Format format = collapsed ? StatusText.Format.MINI :
                above ? StatusText.Format.HEADER : StatusText.Format.FULL;
        if (label.update(format) || measuredWidth != width) {
            measuredWidth = width;
            label.measure(MeasureSpec.makeMeasureSpec(width, MeasureSpec.AT_MOST),
                    MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED));
        }
        int w = label.getMeasuredWidth(), h = label.getMeasuredHeight();
        int top = (above ? bounds.top : bounds.bottom) - h - margin;
        WindowInsets insets = decor.getRootWindowInsets();
        int safe = insets == null ? 0 : insets.getInsets(WindowInsets.Type.systemBars()
                | WindowInsets.Type.displayCutout()).top;
        top = Math.max(top, Math.max(frame.top, safe));
        if (top + h > (above ? bounds.top : bounds.bottom) || (!above && top < bounds.top)) return false;
        if (attached != parent) {
            detach();
            parent.getOverlay().add(label);
            attached = parent;
        }
        parent.getLocationInWindow(origin);
        int x = bounds.centerX() - w / 2 - origin[0], y = top - origin[1];
        label.layout(x, y, x + w, y + h);
        return true;
    }
}
