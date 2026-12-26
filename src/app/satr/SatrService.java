package app.satr;

import android.accessibilityservice.AccessibilityService;
import android.content.Context;
import android.content.Intent;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Region;
import android.os.Bundle;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.Parcelable;
import android.os.SystemClock;
import android.text.TextUtils;
import android.view.View;
import android.view.WindowManager;
import android.view.WindowManager.LayoutParams;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.accessibility.AccessibilityWindowInfo;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/** Reads the text on screen and draws a mask over every word the matcher finds. */
public final class SatrService extends AccessibilityService {
    static volatile boolean on;
    /** App package: most bars at once, how many of those cover a whole text box, slowest scan in ms. Never any text. */
    static final Map<String, int[]> stats = new ConcurrentHashMap<>();

    private static final String WHERE = AccessibilityNodeInfo.EXTRA_DATA_TEXT_CHARACTER_LOCATION_KEY;
    private static final int FOLLOW_MS = 400;  // Android reports scrolling only every 100 ms, so keep moving bars in between
    private static final int FRAME_MS = 16;
    private static final int MOST_LETTERS = 20_000;  // Android gives the places of no more letters at once

    /** A piece of text with a swear word, and the part of the screen hidden behind windows in front of it. */
    private record Hit(AccessibilityNodeInfo node, Region behind) {}

    private static volatile SatrService live;

    private final List<Hit> hits = new ArrayList<>();  // worker thread only
    private final Set<Integer> counted = Collections.newSetFromMap(new LinkedHashMap<>() {
        @Override protected boolean removeEldestEntry(Map.Entry<Integer, Boolean> eldest) { return size() > 3000; }
    });
    private final Runnable scan = this::scan, follow = this::follow;
    private Store store;
    private Guard guard;
    private boolean arrived;  // the user has left the page where the service was just switched on
    HandlerThread thread;
    private Handler worker;
    private Matcher matcher;
    Bars bars;
    private volatile long movingUntil, nextScan;

    @Override protected void onServiceConnected() {
        if (worker != null) return;
        store = new Store(this);
        matcher = Matcher.load(this, store);
        guard = new Guard(this);
        bars = new Bars(this);
        LayoutParams p = new LayoutParams(LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                LayoutParams.FLAG_NOT_TOUCHABLE | LayoutParams.FLAG_NOT_FOCUSABLE
                        | LayoutParams.FLAG_LAYOUT_IN_SCREEN | LayoutParams.FLAG_LAYOUT_NO_LIMITS, PixelFormat.TRANSLUCENT);
        p.layoutInDisplayCutoutMode = LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS;
        p.setFitInsetsTypes(0);
        getSystemService(WindowManager.class).addView(bars, p);
        thread = new HandlerThread("satr");
        thread.start();
        worker = new Handler(thread.getLooper());
        stats.clear();
        live = this;
        on = true;
        Watch.schedule(this);
        Watch.check(this, true);
        worker.post(scan);
    }

    /** Call after changing the words or the strict mode. */
    static void reload() {
        SatrService s = live;
        if (s == null) return;
        s.worker.post(() -> {
            s.matcher.rules = Matcher.rules(s, s.store);
            s.scan();
        });
    }

    @Override public void onAccessibilityEvent(AccessibilityEvent event) {
        if (worker == null) return;
        long now = SystemClock.uptimeMillis();
        if (event.getEventType() == AccessibilityEvent.TYPE_VIEW_SCROLLED) {
            movingUntil = now + FOLLOW_MS;
            if (!worker.hasCallbacks(follow)) worker.post(follow);
        }
        if (!worker.hasCallbacks(scan)) worker.postAtTime(scan, Math.max(now, nextScan));
    }

    @Override public void onInterrupt() {}

    @Override public boolean onUnbind(Intent intent) {
        stopped();
        return false;
    }

    private void stopped() {
        if (!on) return;
        on = false;
        live = null;
        Watch.check(this, false);
    }

    @Override public void onDestroy() {
        stopped();
        if (worker != null) {
            guard.show(false);
            thread.quitSafely();
            getSystemService(WindowManager.class).removeView(bars);
        }
        super.onDestroy();
    }

    private void scan() {
        long start = SystemClock.uptimeMillis();
        hits.clear();
        Region behind = new Region();
        String app = null;
        boolean risky = false;
        int fresh = 0;
        for (AccessibilityWindowInfo window : getWindows()) {  // front to back
            if (window.getType() == AccessibilityWindowInfo.TYPE_ACCESSIBILITY_OVERLAY) continue;
            AccessibilityNodeInfo root = window.getRoot(AccessibilityNodeInfo.FLAG_PREFETCH_DESCENDANTS_HYBRID);
            if (root != null) {
                String name = String.valueOf(root.getPackageName());
                if (window.isActive()) app = name;
                if (Guard.watches(name)) risky |= guard.risky(root, name);
                // The app draws its own preview. Never obscure settings or count a test sentence.
                if (!name.equals(getPackageName())) fresh += collect(root, new Region(behind), 0);
            }
            Region region = new Region();
            window.getRegionInScreen(region);
            behind.op(region, Region.Op.UNION);
        }
        arrived |= !risky;
        boolean shut = risky && arrived && !store.open();
        getMainExecutor().execute(() -> guard.show(shut && on));
        if (shut) worker.postDelayed(scan, 500);  // never leave it up by mistake, even if no event comes
        if (fresh > 0) store.covered(fresh);
        int[] drawn = draw();
        int took = (int) (SystemClock.uptimeMillis() - start);
        nextScan = start + 2L * took;  // busy apps send events nonstop: rest as long as the scan took
        if (app != null) stats.merge(app, new int[] {drawn[0], drawn[1], took}, (a, b) ->
                new int[] {Math.max(a[0], b[0]), Math.max(a[1], b[1]), Math.max(a[2], b[2])});
    }

    /** While something scrolls, only re-measure the known words. New ones arrive with the next scan. */
    private void follow() {
        if (!hits.isEmpty()) draw();
        if (SystemClock.uptimeMillis() < movingUntil) worker.postDelayed(follow, FRAME_MS);
    }

    /** Remembers the texts to cover. Returns how many of their words were not there before. */
    private int collect(AccessibilityNodeInfo node, Region behind, int fresh) {
        if (!node.isVisibleToUser()) return fresh;
        CharSequence text = text(node);
        int[] words = matcher.find(text);
        if (words.length > 0) {
            hits.add(new Hit(node, behind));
            if (!node.isEditable() && counted.add(text.toString().hashCode())) fresh += words.length / 2;  // not once per typed letter
        }
        for (int i = 0; i < node.getChildCount(); i++) {
            AccessibilityNodeInfo child = node.getChild(i);
            if (child != null) fresh = collect(child, behind, fresh);
        }
        return fresh;
    }

    private int[] draw() {
        List<Rect> all = new ArrayList<>();
        int whole = 0;
        for (Hit hit : hits) {
            List<Rect> found = new ArrayList<>();
            if (cover(hit.node, found)) whole++;
            for (Rect r : found) if (new Region(r).op(hit.behind, Region.Op.DIFFERENCE)) all.add(r);
        }
        getMainExecutor().execute(() -> bars.show(all));
        return new int[] {all.size(), whole};
    }

    /** Adds the bars for one node. Returns true if the app gave no letter positions, so the whole box is covered. */
    private boolean cover(AccessibilityNodeInfo node, List<Rect> out) {
        for (int attempt = 0; attempt < 2; attempt++) {  // lists reuse their rows, so the text may change under us
            CharSequence text = text(node);
            int[] words = matcher.find(text);
            if (words.length == 0) return false;
            boolean exact = !TextUtils.isEmpty(node.getText()) && node.getAvailableExtraData().contains(WHERE), changed = false;
            Rect box = new Rect();
            out.clear();
            for (int i = 0, next; i < words.length && !changed; i = next) {
                int from = words[i];
                for (next = i + 2; next < words.length && words[next + 1] - from <= MOST_LETTERS; ) next += 2;
                Bundle args = new Bundle();
                args.putInt(AccessibilityNodeInfo.EXTRA_DATA_TEXT_CHARACTER_LOCATION_ARG_START_INDEX, from);
                args.putInt(AccessibilityNodeInfo.EXTRA_DATA_TEXT_CHARACTER_LOCATION_ARG_LENGTH, words[next - 1] - from);
                if (!(exact ? node.refreshWithExtraData(WHERE, args) : node.refresh()) || !node.isVisibleToUser()) return false;
                changed = !TextUtils.equals(text, text(node));
                node.getBoundsInScreen(box);
                @SuppressWarnings("deprecation")  // the newer, typed method is unreliable on Android 13
                Parcelable[] letters = exact ? node.getExtras().getParcelableArray(WHERE) : null;
                exact = letters != null;
                if (!exact) break;
                for (int k = i; k < next && !changed; k += 2) addWord(letters, words[k] - from, words[k + 1] - from, box, out);
            }
            if (changed) continue;
            if (exact) return false;
            // The description may be of a video. Do not cover most of the screen for one.
            if (TextUtils.isEmpty(node.getText()) && box.height() > getResources().getDisplayMetrics().heightPixels / 4) return false;
            out.add(box);
            return true;
        }
        return false;
    }

    /** One bar per line the word is on. Letters scrolled out of view have no position. */
    static void addWord(Parcelable[] letters, int from, int to, Rect box, List<Rect> out) {
        RectF line = null;
        for (int i = from; i <= to; i++) {
            RectF r = i < to && i < letters.length ? (RectF) letters[i] : null;
            if (r != null && r.isEmpty()) continue;  // harakat and joiners have no width of their own
            if (line != null && (i == to || r != null && (r.centerY() < line.top || r.centerY() > line.bottom))) {
                Rect bar = new Rect();
                line.roundOut(bar);
                if (bar.intersect(box)) out.add(bar);
                line = null;
            }
            if (r != null) {
                if (line == null) line = new RectF(r); else line.union(r);
            }
        }
    }

    private static CharSequence text(AccessibilityNodeInfo node) {
        CharSequence text = node.isPassword() ? "" : node.getText();
        if (text == null && node.getChildCount() == 0 && !symbol(node)) text = node.getContentDescription();  // some apps draw their text themselves
        return text == null ? "" : text;
    }

    /** Photos and round buttons are described for blind people ("Like Shatha's photo"). Nobody else sees those words. */
    private static boolean symbol(AccessibilityNodeInfo node) {
        String kind = String.valueOf(node.getClassName());
        if (!kind.endsWith("Button")) return kind.contains("Image");
        Rect box = new Rect();
        node.getBoundsInScreen(box);
        return box.width() < 2 * box.height();  // some apps make a whole row of text one wide button
    }

    static final class Bars extends View {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final int[] at = new int[2];
        List<Rect> rects = List.of();

        Bars(Context context) {
            super(context);
            setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        }

        void show(List<Rect> next) {
            if (next.equals(rects)) return;
            rects = next;
            invalidate();
        }

        @Override protected void onDraw(Canvas canvas) {
            getLocationOnScreen(at);
            canvas.translate(-at[0], -at[1]);
            for (Rect r : rects) Mask.draw(canvas, r.left, r.top, r.right, r.bottom, paint);
        }
    }
}
