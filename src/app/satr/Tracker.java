package app.satr;

import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Region;
import android.graphics.RegionIterator;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.Parcelable;
import android.os.SystemClock;
import android.text.TextUtils;
import android.view.accessibility.AccessibilityNodeInfo;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;

/** One looper owns the tracked rows. Only completed snapshots cross to the UI thread. */
final class Tracker {
    private static final int FRAME_MS = 16, ACTIVE_MS = 8, MOTION_MS = 180;
    private static final int LETTER_GRACE_MS = 112;
    private static final String WHERE = AccessibilityNodeInfo.EXTRA_DATA_TEXT_CHARACTER_LOCATION_KEY;
    private static final int MOST_LETTERS = 20_000;

    private final SatrService service;
    private final Handler handler;
    private final Handler display = Handler.createAsync(Looper.getMainLooper());
    private final List<Hit> hits = new ArrayList<>();
    private record Departed(Hit hit, long expires) {}
    private final List<Departed> recent = new ArrayList<>(2);
    private record Frame(int page, List<Rect> rects, boolean moving) {}
    private final AtomicReference<Frame> latest = new AtomicReference<>();
    private final Runnable tick = this::tick;
    private final Runnable settled = this::settled;
    private int page, probe;
    private long movingUntil, watchUntil;
    private boolean precise, dirty, lastSolid;
    private String app;
    private int scanTime;

    Tracker(SatrService service, Looper looper) {
        this.service = service;
        handler = new Handler(looper);
    }

    void reset() {
        handler.post(() -> {
            handler.removeCallbacks(tick);
            handler.removeCallbacks(settled);
            hits.clear();
            recent.clear();
            probe = 0;
            movingUntil = watchUntil = 0;
            precise = dirty = lastSolid = false;
            app = null;
        });
    }

    void scroll(int generation) {
        // Cancel a due timer before the event joins the queue. If a request is
        // already in flight, wake() below also replaces its follow-up timer.
        handler.removeCallbacks(tick);
        handler.post(() -> {
            if (!service.current(generation)) return;
            page = generation;
            motion();
            precise = true;  // The text can scroll inside a view whose bounds did not move.
            if (!hits.isEmpty() || !recent.isEmpty()) wake();
        });
    }

    private void motion() {
        movingUntil = SystemClock.uptimeMillis() + MOTION_MS;
        watchUntil = movingUntil + 2000;
        // A final pass finds newly visible rows even when scrolling ended mid-scan.
        handler.removeCallbacks(settled);
        handler.postAtTime(settled, movingUntil);
    }

    private void settled() {
        if (service.current(page)) service.requestScan(0);
    }

    /** A slow subtree later in the window must not hold up a match found above it. */
    void found(int generation, int pass, AccessibilityNodeInfo node, Region visible, int[] words) {
        handler.post(() -> {
            if (!service.current(generation)) return;
            page = generation;
            recent.removeIf(row -> row.hit.node.equals(node));
            CharSequence text = SatrService.text(node);
            for (int i = 0; i < hits.size(); i++) {
                Hit old = hits.get(i);
                if (old.pass != pass && old.node.equals(node)) {
                    // A discovery pass can be older than our last sample. Keep measured
                    // geometry during motion and recheck the layout once things settle.
                    if (TextUtils.equals(old.text, text) && Arrays.equals(old.words, words)) {
                        old.pass = pass;
                        old.node = node;
                        dirty |= !old.visible.equals(visible);
                        old.visible = visible;
                        old.verify = SystemClock.uptimeMillis() >= movingUntil;
                    } else {
                        hits.set(i, new Hit(pass, node, visible, text, words));
                        dirty = true;
                        wake();
                    }
                    return;
                }
            }
            if (hits.isEmpty()) watchUntil = SystemClock.uptimeMillis() + 2000;
            hits.add(new Hit(pass, node, visible, text, words));
            wake();
        });
    }

    /** Reconcile the old rows only after the scanner has visited the entire window. */
    void finish(int generation, int pass, String name, int took, Set<Integer> incomplete) {
        handler.post(() -> {
            if (!service.current(generation)) return;
            page = generation;
            app = name;
            scanTime = took;
            // A null root or child is common while a list recycles its rows. Only
            // retain a missing row if its own handle can still confirm the match.
            boolean retry = false;
            for (int i = hits.size() - 1; i >= 0; --i) {
                Hit hit = hits.get(i);
                if (hit.pass == pass) continue;
                if (incomplete.contains(hit.node.getWindowId())) {
                    hit.verify = true;
                    retry = true;
                } else if (!hit.pending && SystemClock.uptimeMillis() < movingUntil) {
                    // A fast-moving row can leave and re-enter before this pass ends.
                    hit.verify = true;
                } else {
                    hits.remove(i);
                    dirty = true;
                }
            }
            if (retry) service.retry(generation);
            wake();
        });
    }

    /** Only called on this looper. A wakeup arriving during an IPC replaces the next timer. */
    private void wake() {
        handler.removeCallbacks(tick);
        handler.post(tick);
    }

    /** Keep at most two recently departed, non-editable matches on this page.
     * A reused list item must prove its identity again before it can draw. */
    private void departed(Hit hit) {
        if (hit.pending || hit.whole || hit.replaced || hit.node.isPassword() || hit.node.isEditable()
                || hit.node.isVisibleToUser() || TextUtils.isEmpty(hit.node.getText())) return;
        if (recent.size() == 2) recent.remove(0);
        recent.add(new Departed(hit, SystemClock.uptimeMillis() + 2500));
    }

    /** Ask for letters and identity in the same reply. Do not wait for a second
     * round trip to the other app on the first visible frame. */
    private boolean checkReturn(Departed row, int maxHeight) {
        Hit hit = row.hit;
        hit.last = null;
        hit.lead = hit.trail = hit.lastDy = 0;
        hit.sampledAt = SystemClock.uptimeMillis();
        boolean ok = hit.sample(true, maxHeight);
        if (hit.node.isPassword() || hit.node.isEditable()) return false;
        if (!ok) {
            if (!hit.replaced && !hit.node.isVisibleToUser() && recent.size() < 2) recent.add(row);
            return false;
        }
        hit.verify = false;
        hits.add(hit);
        dirty = true;
        return true;
    }

    private void tick() {
        int generation = page;
        if (!service.current(generation)) return;
        long start = SystemClock.uptimeMillis();
        boolean moving = start < movingUntil;
        boolean stale = false, moved = false;
        // Reserve one offscreen probe, but serve visible words first.
        if (!recent.isEmpty()) recent.removeIf(row -> start >= row.expires);
        Departed candidate = recent.isEmpty() ? null : recent.remove(0);
        int count = hits.size();
        // In a quiet feed sweep up to eight rows in two probes. Start at the probe
        // itself so the first movement also wakes rows earlier in the list.
        int batch = Math.min(4, (count + 1) / 2);
        int i = moving || count == 0 ? 0 : Math.floorMod(probe, count);
        if (!moving) probe = i + batch;
        int maxDescriptionHeight = service.getResources().getDisplayMetrics().heightPixels / 4;
        long sent = start;
        for (int n = 0; n < count; ++n) {
            if (i == hits.size()) i = 0;
            Hit hit = hits.get(i);
            if (hit.pending || hit.verify || precise || (moving || n < batch) && start - hit.sampledAt >= ACTIVE_MS) {
                if (!service.current(generation)) return;
                long requested = SystemClock.uptimeMillis();
                if (!hit.sample(precise || hit.verify || moving && hit.internal, maxDescriptionHeight)) {
                    // A new match can go stale even before its first measurement.
                    // Ignore unusable initial descriptions (e.g. a whole video).
                    stale |= !hit.pending || hit.replaced;
                    dirty = true;
                    hits.remove(i);
                    departed(hit); // a swipe can start before its first scroll event
                    continue;
                }
                hit.verify = false;
                // An IPC that took most of the frame must not suppress the next probe.
                hit.sampledAt = requested;
                dirty |= hit.changed;
                if (hit.moved) moving = moved = true;
                // Do not make the first word wait an extra frame for a slow list.
                if (dirty && n + 1 < count && SystemClock.uptimeMillis() - sent >= FRAME_MS / 2) {
                    present(generation, moving, false);
                    sent = SystemClock.uptimeMillis();
                }
            }
            i++;
        }
        precise = false;
        if (!service.current(generation)) return;
        if (candidate != null) {
            if (dirty) present(generation, moving, false);
            if (checkReturn(candidate, maxDescriptionHeight)) moving = moved = true;
            if (!service.current(generation)) return;
        }
        if (moved) motion();
        if (stale) service.retry(generation);
        if (dirty || lastSolid != moving || app != null) present(generation, moving, true);
        if (hits.isEmpty() && recent.isEmpty()) return;
        // Brief pauses between successive swipes still need a quick first sample.
        // Poll at half-frame intervals only during motion on light pages. Back
        // off when the provider is slow, the list is busy or a gesture ends.
        int interval = FRAME_MS;
        if (moving && !hits.isEmpty() && hits.size() + recent.size() <= 2) interval = ACTIVE_MS;
        else if (!moving && start >= watchUntil) interval = hits.size() == 1 && recent.isEmpty() ? 80 : 40;
        handler.postAtTime(tick, Math.max(start + interval, SystemClock.uptimeMillis() + 2));
    }

    private void present(int generation, boolean moving, boolean complete) {
        dirty = false;
        List<Rect> frame = new ArrayList<>();
        int whole = 0;
        for (Hit hit : hits) {
            if (hit.whole) whole++;
            hit.append(frame, moving);
        }
        if (complete && app != null) {
            SatrService.stats.merge(app, new int[] {frame.size(), whole, scanTime}, (a, b) ->
                    new int[] {Math.max(a[0], b[0]), Math.max(a[1], b[1]), Math.max(a[2], b[2])});
            app = null;
        }
        lastSolid = moving;
        // Keep at most one UI callback queued. If the UI stalls, skip obsolete positions.
        if (latest.getAndSet(new Frame(generation, frame, moving && !frame.isEmpty())) == null) {
            display.post(() -> {
                Frame next = latest.getAndSet(null);
                if (service.current(next.page)) service.bars.show(next.rects, next.moving);
            });
        }
    }

    private static final class Hit {
        int pass;
        AccessibilityNodeInfo node;
        final CharSequence text;
        Region visible;
        final int[] words;
        final Rect box = new Rect(), nextBox = new Rect();
        final List<Rect> positions = new ArrayList<>();
        Rect last;
        boolean pending = true, whole, moved, changed, internal, verify, replaced;
        long sampledAt, keepLeadUntil, retryLettersUntil;
        int lead, trail, lastDy;

        Hit(int pass, AccessibilityNodeInfo node, Region visible, CharSequence text, int[] words) {
            this.pass = pass;
            this.node = node;
            this.visible = visible;
            this.words = words;
            this.text = text;
        }

        private boolean sameRow() {
            if (!node.isVisibleToUser()) return false;
            replaced = !TextUtils.equals(text, SatrService.text(node));
            return !replaced;
        }

        /** Only translate cached letter coordinates when the row's layout and content still match. */
        boolean sample(boolean precise, int maxHeight) {
            changed = pending;
            boolean wasWhole = whole;
            int oldLeft = box.left, oldTop = box.top;
            boolean exact = !TextUtils.isEmpty(node.getText()) && node.getAvailableExtraData().contains(WHERE);
            boolean measure = exact && (pending || precise || retryLettersUntil != 0
                    || node.isEditable() || node.isScrollable() || positions.isEmpty());
            if (!measure) {
                if (!node.refresh()) {
                    replaced = true;
                    return false;
                }
                if (!sameRow()) return false;
                node.getBoundsInScreen(nextBox);
                if (nextBox.isEmpty()) return false;
                if (!exact || whole) {
                    if (!missingLetters(maxHeight)) return false;
                } else if (!sameSize()) {
                    measure = true;  // reflow or a line crossed the edge of the viewport
                } else translate();
            }
            if (measure && !measure(maxHeight)) return false;
            pending = false;
            Rect first = positions.isEmpty() ? null : positions.get(0);
            moved = whole == wasWhole && first != null && last != null
                    && (first.top != last.top || first.left != last.left);
            if (measure && moved && !whole && (first.left - last.left != box.left - oldLeft
                    || first.top - last.top != box.top - oldTop)) internal = true;
            changed |= measure || moved || whole != wasWhole;
            // A scroll event and a timer can report the same frame. Don't retract
            // the margin in between. A direction reversal takes effect immediately.
            long now = SystemClock.uptimeMillis();
            if (moved && !whole) {
                int dy = first.top - last.top;
                int limit = first.height();
                // Only sustained fast motion can justify more than one line of padding.
                // A jump, a reversal or a slow drag must never activate this.
                boolean fast = Math.abs(dy) >= limit;
                boolean sustained = now < keepLeadUntil && dy != 0
                        && Integer.signum(dy) == Integer.signum(lastDy);
                if (fast && sustained && Math.abs(lastDy) >= limit)
                    limit = Math.max(limit, Math.min(3 * limit, maxHeight / 2));
                // The app and our surface can reach the display in either order.
                // Share the same bounded margin between the two positions instead
                // of uncovering the old frame when our transaction lands first.
                trail = sustained && Math.abs(dy) > first.height() / 3
                        ? Integer.signum(dy) * Math.min(Math.abs(dy), Math.min(first.height(), limit / 2)) : 0;
                lead = Math.max(-limit, Math.min(limit, 2 * dy)) - trail;
                lastDy = dy;
                keepLeadUntil = now + (fast ? 4 : 2) * FRAME_MS;
            } else if (first == null || whole || now >= keepLeadUntil) {
                changed |= lead != 0;
                lead = trail = lastDy = 0;
            }
            if (first == null) last = null;
            else if (last == null) last = new Rect(first);
            else last.set(first);
            return true;
        }

        private boolean sameSize() {
            return box.width() == nextBox.width() && box.height() == nextBox.height();
        }

        private void translate() {
            if (box.equals(nextBox)) return;
            for (Rect r : positions) r.offset(nextBox.left - box.left, nextBox.top - box.top);
            box.set(nextBox);
        }

        /** A provider may omit coordinates for a single frame. Only bridge that gap
         * for a validated, unchanged row whose text moves with its outer bounds. */
        private boolean missingLetters(int maxHeight) {
            if (!whole && !pending && !internal && !positions.isEmpty() && sameSize()
                    && !node.isEditable() && !node.isScrollable()) {
                long now = SystemClock.uptimeMillis();
                if (retryLettersUntil == 0) retryLettersUntil = now + LETTER_GRACE_MS;
                if (now < retryLettersUntil) {
                    translate();
                    return true;
                }
            }
            return fallback(maxHeight);
        }

        private boolean fallback(int maxHeight) {
            if (TextUtils.isEmpty(node.getText()) && nextBox.height() > maxHeight) return false;
            changed |= !whole || !box.equals(nextBox);
            retryLettersUntil = 0;
            whole = true;
            box.set(nextBox);
            positions.clear();
            positions.add(box);
            return true;
        }

        @SuppressWarnings("deprecation")  // Typed parcelable arrays are unreliable on Android 13.
        private boolean measure(int maxHeight) {
            for (int i = 0, next; i < words.length; i = next) {
                int from = words[i];
                for (next = i + 2; next < words.length && words[next + 1] - from <= MOST_LETTERS; ) next += 2;
                Bundle args = new Bundle();
                args.putInt(AccessibilityNodeInfo.EXTRA_DATA_TEXT_CHARACTER_LOCATION_ARG_START_INDEX, from);
                args.putInt(AccessibilityNodeInfo.EXTRA_DATA_TEXT_CHARACTER_LOCATION_ARG_LENGTH, words[next - 1] - from);
                if (!node.refreshWithExtraData(WHERE, args)) {
                    replaced = true;
                    return false;
                }
                if (!sameRow()) return false;
                node.getBoundsInScreen(nextBox);
                if (nextBox.isEmpty()) return false;
                Parcelable[] letters = node.getExtras().getParcelableArray(WHERE);
                if (letters == null || letters.length == 0)
                    return i == 0 ? missingLetters(maxHeight) : fallback(maxHeight);
                if (i == 0) {
                    positions.clear();
                    whole = false;
                    retryLettersUntil = 0;
                }
                box.set(nextBox);
                for (int k = i; k < next; k += 2) addWord(letters, words[k] - from, words[k + 1] - from, box, positions);
            }
            return true;
        }

        /** Publish copies. The next sample may move the originals before the UI draws. */
        void append(List<Rect> out, boolean moving) {
            for (Rect position : positions) {
                Rect r = new Rect(position);
                if (moving) {
                    r.top += Math.min(0, lead) - Math.max(0, trail);
                    r.bottom += Math.max(0, lead) - Math.min(0, trail);
                }
                if (visible.quickContains(r)) out.add(r);
                else if (!visible.quickReject(r)) {
                    Region clipped = new Region(r);
                    clipped.op(visible, Region.Op.INTERSECT);
                    RegionIterator parts = new RegionIterator(clipped);
                    while (parts.next(r)) out.add(new Rect(r));
                }
            }
        }
    }

    /** One bar per line the word is on. Letters scrolled out of view have no position. */
    static void addWord(Parcelable[] letters, int from, int to, Rect box, List<Rect> out) {
        RectF line = null;
        for (int i = from; i <= to; i++) {
            RectF r = i < to && i < letters.length && letters[i] instanceof RectF rect ? rect : null;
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
}
