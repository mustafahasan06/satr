package app.satr;

import android.accessibilityservice.AccessibilityService;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.Region;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.Looper;
import android.os.PowerManager;
import android.os.SystemClock;
import android.view.View;
import android.view.WindowManager;
import android.view.WindowManager.LayoutParams;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.accessibility.AccessibilityWindowInfo;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/** Discover new words separately from the time-critical job of following already visible words. */
public final class SatrService extends AccessibilityService {
    static volatile boolean on;
    /** Per app: most bars, most whole text boxes, slowest discovery pass in ms. No text. */
    static final Map<String, int[]> stats = new ConcurrentHashMap<>();
    private static volatile SatrService live;

    private final Set<Integer> counted = Collections.newSetFromMap(new LinkedHashMap<>() {
        @Override protected boolean removeEldestEntry(Map.Entry<Integer, Boolean> eldest) { return size() > 3000; }
    });
    private final Runnable scan = this::scan;
    private Store store;
    private Guard guard;
    private boolean arrived, connected;
    private volatile boolean retryAvailable;
    HandlerThread thread, trackingThread;
    private Handler worker;
    private Tracker tracker;
    private Matcher matcher;
    Bars bars;
    private volatile int generation;
    private volatile boolean awake;
    private long queuedAt = Long.MAX_VALUE;
    private volatile long nextScan;
    private int pass;

    private final BroadcastReceiver display = new BroadcastReceiver() {
        @Override public void onReceive(Context context, Intent intent) {
            awake = Intent.ACTION_SCREEN_ON.equals(intent.getAction());
            reset();
            if (awake) requestScan(0);
        }
    };

    @Override protected void onServiceConnected() {
        if (connected) return;
        connected = true;
        arrived = false;
        retryAvailable = true;
        queuedAt = Long.MAX_VALUE;
        nextScan = 0;
        store = new Store(this);
        matcher = Matcher.load(this, store);
        guard = new Guard(this);
        bars = new Bars(this);
        LayoutParams p = new LayoutParams(LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                LayoutParams.FLAG_NOT_TOUCHABLE | LayoutParams.FLAG_NOT_FOCUSABLE
                        | LayoutParams.FLAG_HARDWARE_ACCELERATED
                        | LayoutParams.FLAG_LAYOUT_IN_SCREEN | LayoutParams.FLAG_LAYOUT_NO_LIMITS, PixelFormat.TRANSLUCENT);
        p.layoutInDisplayCutoutMode = LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS;
        p.setFitInsetsTypes(0);
        getSystemService(WindowManager.class).addView(bars, p);
        thread = new HandlerThread("satr-scan");
        thread.start();
        worker = new Handler(thread.getLooper());
        trackingThread = new HandlerThread("satr-track", android.os.Process.THREAD_PRIORITY_DISPLAY);
        trackingThread.start();
        tracker = new Tracker(this, trackingThread.getLooper());
        stats.clear();
        IntentFilter filter = new IntentFilter(Intent.ACTION_SCREEN_OFF);
        filter.addAction(Intent.ACTION_SCREEN_ON);
        registerReceiver(display, filter, RECEIVER_NOT_EXPORTED);
        awake = getSystemService(PowerManager.class).isInteractive();
        live = this;
        on = true;
        Watch.schedule(this);
        Watch.check(this, true);
        requestScan(0);
    }

    /** Called on the main thread after changing the words or strict mode. */
    static void reload() {
        SatrService s = live;
        if (s == null) return;
        s.reset();
        s.worker.postAtFrontOfQueue(() -> {
            s.matcher.rules = Matcher.rules(s, s.store);
            s.requestScan(0);
        });
    }

    @Override public void onAccessibilityEvent(AccessibilityEvent event) {
        if (live != this || !awake) return;
        retryAvailable = true;
        switch (event.getEventType()) {
            case AccessibilityEvent.TYPE_WINDOWS_CHANGED, AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED -> {
                if (event.getEventType() == AccessibilityEvent.TYPE_WINDOWS_CHANGED
                        && event.getWindowChanges() == AccessibilityEvent.WINDOWS_CHANGE_TITLE) {
                    requestScan(nextScan);
                } else {
                    reset();
                    requestScan(0);
                }
            }
            case AccessibilityEvent.TYPE_VIEW_SCROLLED -> {
                // Never add a batched scroll delta to coordinates that may already include it.
                tracker.scroll(generation);
                requestScan(nextScan);
            }
            default -> requestScan(nextScan);
        }
    }

    /** Wake an existing delayed scan early for navigation. Allow at most one pending pass. */
    synchronized void requestScan(long when) {
        if (live != this || !awake || when >= queuedAt) return;
        if (queuedAt != Long.MAX_VALUE) worker.removeCallbacks(scan);
        queuedAt = when;
        worker.postAtTime(scan, when);
    }

    /** One retry per event even if the remote app keeps returning stale nodes. */
    synchronized void retry(int page) {
        if (!current(page) || !retryAvailable) return;
        retryAvailable = false;
        requestScan(nextScan);
    }

    boolean current(int page) { return live == this && awake && page == generation; }

    /** Invalidate work already in flight, including frames posted to the main looper. */
    private synchronized void reset() {
        generation++;
        retryAvailable = true;
        tracker.reset();
        bars.show(List.of(), false);
    }

    @Override public void onInterrupt() {}

    @Override public boolean onUnbind(Intent intent) {
        stopped();
        return false;
    }

    private void stopped() {
        if (!connected) return;
        connected = false;
        if (live == this) {
            on = false;
            live = null;
        }
        awake = false;
        reset();
        guard.show(false);
        unregisterReceiver(display);
        worker.removeCallbacksAndMessages(null);
        thread.quitSafely();
        trackingThread.quitSafely();
        getSystemService(WindowManager.class).removeView(bars);
        if (live == null) Watch.check(this, false);
    }

    @Override public void onDestroy() {
        stopped();
        super.onDestroy();
    }

    private void scan() {
        int page;
        synchronized (this) {
            if (Looper.myLooper() != worker.getLooper()) return;
            queuedAt = Long.MAX_VALUE;
            page = generation;
        }
        if (!current(page)) return;
        int id = ++pass;
        long start = SystemClock.uptimeMillis();
        // Limit bursts even when events arrive during a scan. A slow traversal never adds
        // another whole traversal's worth of delay before accepting the next request.
        nextScan = start + 64;
        Region behind = new Region();
        Set<Integer> incomplete = new HashSet<>();
        String app = null;
        boolean risky = false;
        int fresh = 0;
        for (AccessibilityWindowInfo window : getWindows()) {  // front to back
            if (!current(page)) return;
            if (window.getType() == AccessibilityWindowInfo.TYPE_ACCESSIBILITY_OVERLAY) continue;
            Region visible = new Region();
            window.getRegionInScreen(visible);
            visible.op(behind, Region.Op.DIFFERENCE);
            behind.op(visible, Region.Op.UNION);
            if (visible.isEmpty()) continue;
            AccessibilityNodeInfo root = window.getRoot(AccessibilityNodeInfo.FLAG_PREFETCH_DESCENDANTS_HYBRID);
            if (root == null) {
                incomplete.add(window.getId());
                continue;
            }
            String name = String.valueOf(root.getPackageName());
            if (window.isActive()) app = name;
            if (Guard.watches(name)) risky |= guard.risky(root, name);
            if (!name.equals(getPackageName())) fresh += collect(root, visible, page, id, incomplete);
        }
        if (!current(page)) return;
        arrived |= !risky;
        boolean shut = risky && arrived && !store.open();
        getMainExecutor().execute(() -> { if (current(page)) guard.show(shut); });
        if (shut) requestScan(SystemClock.uptimeMillis() + 500);
        if (fresh > 0) store.covered(fresh);
        int took = (int) (SystemClock.uptimeMillis() - start);
        tracker.finish(page, id, app, took, incomplete);
    }

    /** Once handed off, only the tracker may touch the node. No second matching pass per frame. */
    private int collect(AccessibilityNodeInfo node, Region visible, int page, int id, Set<Integer> incomplete) {
        if (!current(page) || !node.isVisibleToUser()) return 0;
        int fresh = 0;
        for (int i = 0, n = node.getChildCount(); i < n && current(page); i++) {
            AccessibilityNodeInfo child = node.getChild(i);
            if (child == null) incomplete.add(node.getWindowId());
            else fresh += collect(child, visible, page, id, incomplete);
        }
        if (!current(page)) return fresh;
        CharSequence text = text(node);
        if (text.length() == 0) return fresh;
        int[] words = matcher.find(text);
        if (words.length != 0) {
            if (!node.isEditable() && counted.add(text.toString().hashCode())) fresh += words.length / 2;
            tracker.found(page, id, node, visible, words);
        }
        return fresh;
    }

    static CharSequence text(AccessibilityNodeInfo node) {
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
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG), black = new Paint(0);
        private final OverlayLayers layers = new OverlayLayers();
        private int composed;
        boolean moving;
        private final int[] at = new int[2];
        List<Rect> rects = List.of();

        Bars(Context context) {
            super(context);
            black.setColor(Color.BLACK);
            setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        }

        void show(List<Rect> next, boolean scrolling) {
            if (moving == scrolling && next.equals(rects)) return;
            moving = scrolling;
            boolean clearCanvas = composed < rects.size();
            rects = next;
            compose();
            if (clearCanvas || composed < rects.size()) invalidate();
        }

        private void compose() {
            if (!isAttachedToWindow() || !isHardwareAccelerated()) return;
            getLocationOnScreen(at);
            composed = layers.show(getRootSurfaceControl(), rects, moving, at[0], at[1]);
        }

        @Override protected void onLayout(boolean changed, int l, int t, int r, int b) {
            if (changed && !rects.isEmpty()) {
                compose();
                invalidate();
            }
        }

        @Override protected void onDetachedFromWindow() {
            layers.release();
            composed = 0;
            super.onDetachedFromWindow();
        }

        @Override protected void onDraw(Canvas canvas) {
            getLocationOnScreen(at);
            canvas.translate(-at[0], -at[1]);
            for (int i = composed; i < rects.size(); ++i) {
                Rect r = rects.get(i);
                if (moving) canvas.drawRect(r, black);
                else Mask.draw(canvas, r.left, r.top, r.right, r.bottom, paint);
            }
        }
    }
}
