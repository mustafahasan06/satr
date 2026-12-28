package app.satr;

import static org.junit.Assert.*;
import static org.robolectric.Shadows.shadowOf;

import android.app.Activity;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Rect;
import android.os.Bundle;
import android.os.Looper;
import android.view.View;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import java.time.Duration;
import java.util.List;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.android.controller.ServiceController;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;
import org.robolectric.shadows.ShadowLooper;

/** Real Android text layout, independently controlled queues for discovery and tracking. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 36, qualifiers = "w411dp-h891dp-xxhdpi", shadows = {SatrTest.Node.class, SatrTest.Window.class})
@GraphicsMode(GraphicsMode.Mode.NATIVE)
public class TrackingTest {
    private Activity activity;
    private ScrollView feed;
    private TextView row;
    private View root;
    private Rect screen, first;
    private ServiceController<SatrService> controller;
    private SatrService service;
    private ShadowLooper scan, track, main;
    private int measures, refreshes;
    private boolean missingLetters, editable;

    @Before public void openFeed() {
        activity = Robolectric.buildActivity(Activity.class).setup().visible().get();
        main = shadowOf(Looper.getMainLooper());
        feed = new ScrollView(activity);
        LinearLayout list = new LinearLayout(activity);
        list.setOrientation(LinearLayout.VERTICAL);
        list.addView(new View(activity), 1, 950);
        row = new TextView(activity) {
            @Override public void onInitializeAccessibilityNodeInfo(AccessibilityNodeInfo info) {
                super.onInitializeAccessibilityNodeInfo(info);
                if (editable) info.setEditable(true);
                refreshes++;
            }
            @Override public void addExtraDataToAccessibilityNodeInfo(AccessibilityNodeInfo info, String key, Bundle args) {
                measures++;
                if (missingLetters) info.getExtras().remove(key);
                else super.addExtraDataToAccessibilityNodeInfo(info, key, args);
            }
        };
        row.setTextSize(20);
        row.setPadding(30, 20, 30, 20);
        row.setText("Hello shit world");
        list.addView(row);
        list.addView(new View(activity), 1, 4000);
        feed.addView(list);
        activity.setContentView(feed);
        main.idle();
        feed.scrollTo(0, 500);
        root = activity.getWindow().getDecorView();
        screen = new Rect(0, 0, root.getWidth(), root.getHeight());
        controller = Robolectric.buildService(SatrService.class).create();
        service = controller.get();
        shadowOf(service).setWindows(List.of(SatrTest.window(root, screen)));
        service.onServiceConnected();
        scan = shadowOf(service.thread.getLooper());
        track = shadowOf(service.trackingThread.getLooper());
        scan.pause();
        track.pause();
        scan.idle();
        advance(0);
        first = new Rect(only());
        assertEquals(1, new Store(service).coveredToday());
    }

    @After public void closeFeed() {
        if (controller != null) controller.destroy();
        SatrTest.VIEWS.clear();
    }

    private Rect only() {
        assertEquals("one word", 1, service.bars.rects.size());
        return service.bars.rects.get(0);
    }

    private void advance(long ms) {
        track.idleFor(Duration.ofMillis(ms));
        main.idle();
    }

    private void scrollEvent(int delta) {
        AccessibilityEvent event = new AccessibilityEvent(AccessibilityEvent.TYPE_VIEW_SCROLLED);
        event.setScrollDeltaY(delta);
        service.onAccessibilityEvent(event);
    }

    private void expectCovered(int distance) {
        Rect expected = new Rect(first);
        expected.offset(0, distance);
        Rect actual = only();
        assertTrue(actual + " should contain " + expected, actual.contains(expected));
        assertEquals(expected.width(), actual.width());
        assertTrue("at most one extra line of travel", actual.height() <= expected.height() * 2);
    }

    @Test public void knownWordFollowsWhileFullScanIsBlocked() {
        int baseline = measures;
        // Vertical offsets from the first scroll in the supplied recording, followed by a reversal.
        // Keep the scanner paused throughout. Android has not sent a scroll event yet.
        int[] offsets = {24, 38, 52, 72, 95, 110, 112, 85, 46, 5, -33, -64, -80};
        for (int dy : offsets) {
            feed.scrollTo(0, 500 - dy);
            advance(33);
            expectCovered(dy);
            assertTrue(service.bars.moving);
        }
        assertEquals("unchanged layout uses cached letter geometry", baseline, measures);
        // A delayed, batched delta must not move a second time.
        scrollEvent(80);
        advance(0);
        expectCovered(-80);
        assertEquals(1, new Store(service).coveredToday());
        assertFalse("full scan is still pending", scan.isIdle());
    }

    @Test public void replayVerticalMotionWithNoScanOrScrollEvents() {
        // One offset in pixels per frame, sampled at about 30 fps. No video or text
        // from the recording. This tests geometry, not the phone's real IPC timing.
        int[] offsets = {
            0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 24, 38, 52, 72, 95,
            110, 112, 112, 112, 112, 112, 112, 112, 112, 112, 112, 112, 112, 112, 112, 112,
            112, 112, 156, 185, 200, 217, 222, 222, 219, 214, 212, 211, 211, 211, 211, 211,
            211, 211, 211, 211, 211, 211, 211, 211, 237, 283, 307, 315, 318, 319, 320, 320,
            320, 320, 320, 320, 320, 320, 320, 320, 320, 320, 320, 320, 320, 320, 370, 395,
            418, 454, 475, 477, 477, 477, 477, 477, 477, 477, 477, 477, 477, 477, 477, 477,
            477, 477, 477, 477, 477, 477, 477, 462, 396, 352, 318, 286, 270, 265, 263, 263,
            263, 263, 263, 263, 263, 236, 193, 152, 114, 83, 67, 66, 66, 66, 66, 66,
            66, 66, 66, 66, 66, 66, 66, 66, 66, 41, -4, -48, -78, -98, -108, -108,
            -108, -108, -108, -108, -108, -108, -108, -108, -108, -108, -107, -101, -96, -92, -91, -90,
            -90, -90, -90, -90, -61, -18, 33, 67, 84, 94, 99, 102, 103, 103, 103, 103,
            103, 103, 103, 100, 98, 97, 97, 97, 97, 97, 97, 97, 97, 97, 97, 132,
            156, 170, 181, 187, 187, 187, 186, 185, 185, 185, 185, 185, 185, 185, 185, 185,
            185, 185, 185, 185, 185, 185, 185, 187, 232, 288, 308, 322, 322, 322, 321, 320,
            320, 318, 317, 316, 316, 316, 316, 316, 316, 316, 316, 316, 316, 316, 316, 316,
            316, 316
        };
        int before = measures;
        for (int offset : offsets) {
            feed.scrollTo(0, 500 - offset);
            advance(33);
            expectCovered(offset);
        }
        assertEquals(before, measures);
        assertFalse(service.bars.moving);
    }

    @Test public void eventWakesIdleProbeAndBlackCoverSettles() {
        advance(2500);
        feed.scrollTo(0, 618);
        for (int i = 0; i < 24; i++) scrollEvent(118);
        int before = refreshes;
        advance(0);
        expectCovered(-118);
        assertTrue(service.bars.moving);
        assertEquals("one measurement for the burst", 1, refreshes - before);
        Bitmap b = Bitmap.createBitmap(screen.width(), screen.height(), Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(b);
        service.bars.draw(canvas);
        int x = first.centerX(), y = first.centerY() - 118;
        assertEquals(Color.BLACK, b.getPixel(x, y));
        assertEquals(0, Color.alpha(b.getPixel(first.left - 1, y)));
        // No additional event. Follow the moving row again within one tracking period.
        feed.scrollTo(0, 660);
        advance(16);
        expectCovered(-160);
        advance(250);
        assertFalse(service.bars.moving);
        assertEquals(first.height(), only().height());
        b.eraseColor(0);
        service.bars.draw(canvas);
        int pixel = b.getPixel(x, first.centerY() - 160);
        assertEquals(255, Color.alpha(pixel));
        assertNotEquals(Color.BLACK, pixel);
    }

    @Test public void recycledRowClearsBeforeNextDiscoveryPass() {
        row.setText("Hello Shatha");
        scrollEvent(-1);
        advance(0);
        assertTrue(service.bars.rects.isEmpty());
        int stopped = refreshes;
        advance(1000);
        assertEquals("no more probes after a row leaves", stopped, refreshes);
        row.setText("Hello fuck world");
        scan.idleFor(Duration.ofMillis(100));
        advance(0);
        only();
        row.setInputType(0x81);
        scrollEvent(0);
        advance(0);
        assertTrue(service.bars.rects.isEmpty());
    }

    private void scrollRowOut() {
        feed.scrollTo(0, 1700);
        scrollEvent(1200);
        advance(0);
        assertTrue("no bar for an offscreen row", service.bars.rects.isEmpty());
    }

    @Test public void quickReturnDoesNotWaitForTheScanner() {
        scrollRowOut();
        advance(1550);
        feed.scrollTo(0, 580);
        int before = refreshes;
        scrollEvent(-1120);
        advance(0);
        expectCovered(-80);
        assertEquals("one round trip to validate and place a returning word", 1, refreshes - before);
        assertEquals(1, new Store(service).coveredToday());
    }

    @Test public void quickReturnWorksEvenWhenBothEventsAreLate() {
        feed.scrollTo(0, 1700);
        advance(32);
        assertTrue(service.bars.rects.isEmpty());
        feed.scrollTo(0, 595);
        advance(16);
        expectCovered(-95);
    }

    @Test public void returningRowMustNotHaveBecomeEditable() {
        scrollRowOut();
        editable = true;
        feed.scrollTo(0, 500);
        scrollEvent(-1200);
        advance(100);
        assertTrue(service.bars.rects.isEmpty());
    }

    @Test public void returningRowMustStillHaveTheSameText() {
        scrollRowOut();
        row.setText("Hello Shatha world");
        feed.scrollTo(0, 500);
        scrollEvent(-1200);
        advance(100);
        assertTrue(service.bars.rects.isEmpty());
        int count = refreshes;
        advance(100);
        assertEquals(count, refreshes);
    }

    @Test public void leavingPageForgetsOffscreenMatchesImmediately() {
        scrollRowOut();
        service.onAccessibilityEvent(new AccessibilityEvent(AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED));
        feed.scrollTo(0, 500);
        scrollEvent(-1200);
        advance(100);
        assertTrue("no matches from previous page", service.bars.rects.isEmpty());
    }

    @Test public void offscreenTrackingExpiresAndStops() {
        scrollRowOut();
        advance(3000);
        int count = refreshes;
        advance(600);
        assertEquals(count, refreshes);
        feed.scrollTo(0, 500);
        scrollEvent(-1200);
        advance(64);
        assertTrue("expired matches need rediscovery", service.bars.rects.isEmpty());
    }

    @Test public void maskSpansBothFramesWithoutIncreasingTheMargin() {
        int dy = first.height() / 2;
        feed.scrollTo(0, 500 - dy);
        scrollEvent(-dy);
        advance(0);
        feed.scrollTo(0, 500 - 2 * dy);
        advance(8);
        expectCovered(2 * dy);
        Rect previous = new Rect(first);
        previous.offset(0, dy);
        assertTrue("let the other app finish its frame", only().contains(previous));
    }

    @Test public void fastMarginRequiresRepeatedMotionAndStopsOnReversal() {
        feed.scrollTo(0, 350);
        scrollEvent(-150);
        advance(0);
        expectCovered(150);
        advance(32); // the provider missed a frame during the fling
        feed.scrollTo(0, 200);
        advance(16);
        Rect second = new Rect(first);
        second.offset(0, 300);
        assertTrue(only().contains(second));
        assertTrue(only().height() > first.height() * 2);
        assertTrue(only().height() <= first.height() * 4);
        feed.scrollTo(0, 280);
        advance(16);
        expectCovered(220);
        assertEquals(first.bottom + 220, only().bottom);
    }

    @Test public void delayedUiReceivesLatestPositionOnReversal() {
        for (int dy : new int[] {20, 56, 94, 60, -17}) {
            feed.scrollTo(0, 500 - dy);
            track.idleFor(Duration.ofMillis(33));
        }
        // All five samples finished while the UI looper was stalled.
        assertEquals(first, only());
        main.idle();
        expectCovered(-17);
    }

    @Test public void oldFrameCannotCoverAnotherWindow() {
        feed.scrollTo(0, 552);
        scrollEvent(52);
        track.idle(); // a frame has been posted to main, but not presented
        shadowOf(service).setWindows(List.of(SatrTest.window(new View(activity), screen)));
        service.onAccessibilityEvent(new AccessibilityEvent(AccessibilityEvent.TYPE_WINDOWS_CHANGED));
        main.idle();
        assertTrue(service.bars.rects.isEmpty());
        scan.idle();
        advance(250);
        assertTrue(service.bars.rects.isEmpty());
    }

    @Test public void foregroundWindowClipsEvenPartOfAWord() {
        Rect shade = new Rect(screen);
        shade.bottom = first.centerY();
        shadowOf(service).setWindows(List.of(SatrTest.window(new View(activity), shade), SatrTest.window(root, screen)));
        service.onAccessibilityEvent(new AccessibilityEvent(AccessibilityEvent.TYPE_WINDOWS_CHANGED));
        scan.idle();
        advance(0);
        assertEquals(shade.bottom, only().top);
        assertEquals(first.bottom, only().bottom);
    }

    @Test public void activeWordMovesAgainWithinEightMsThenBacksOff() {
        feed.scrollTo(0, 532);
        scrollEvent(32);
        advance(0);
        expectCovered(-32);
        feed.scrollTo(0, 570);
        advance(8);
        expectCovered(-70);
        advance(2500);
        int count = refreshes;
        advance(400);
        assertTrue("no fast polling at rest", refreshes - count <= 6);
        assertFalse(service.bars.moving);
    }

    @Test public void noScrollEventNeededToStartFollowing() {
        // Observe when the first response arrives, with the discovery looper paused.
        int[] budget = {32, 16, 16, 16};
        int[] offsets = {24, 38, 52, 72};
        for (int i = 0; i < offsets.length; i++) {
            int at = offsets[i];
            feed.scrollTo(0, 500 - at);
            advance(budget[i]);
            expectCovered(at);
            assertEquals(first.top + at, only().top);
        }
    }

    @Test public void scanAfterMotionFindsNewRowsEvenWithoutAnotherEvent() {
        // The first scan sees a clean row. Content arriving near the end of the
        // gesture will only be found by the final pass.
        row.setText("ordinary text");
        scrollEvent(20);
        advance(0);
        scan.idleFor(Duration.ofMillis(90));
        advance(0);
        assertTrue(service.bars.rects.isEmpty());
        row.setText("another shit row");
        main.idle();
        advance(210);
        scan.idle();
        advance(0);
        only();
    }

    @Test public void missingLetterReplyKeepsTheWordNarrowWhileMoving() {
        missingLetters = true;
        feed.scrollTo(0, 534);
        scrollEvent(34);
        advance(0);
        expectCovered(-34);
        int before = measures;
        missingLetters = false;
        feed.scrollTo(0, 558);
        advance(16);
        expectCovered(-58);
        assertTrue("retried the missing coordinates", measures > before);
        advance(220);
        expectCovered(-58);
    }

    @Test public void missingLettersCannotReuseChangedLayoutOrStaleText() {
        missingLetters = true;
        row.setTextSize(27);
        main.idle();
        scrollEvent(0);
        advance(0);
        assertEquals(SatrTest.onScreen(row), only());
        row.setText("Hello Shatha");
        advance(32);
        assertTrue(service.bars.rects.isEmpty());
    }

    @Test public void persistentCoordinateFailureFallsBackThenRecovers() {
        missingLetters = true;
        scrollEvent(0);
        advance(0);
        expectCovered(0);
        advance(260);
        assertEquals(SatrTest.onScreen(row), only());
        int before = measures;
        advance(600);
        assertEquals("no endless exact measurements", before, measures);
        missingLetters = false;
        scrollEvent(0);
        advance(0);
        expectCovered(0);
    }

    @Test public void duplicatePositionDoesNotRemoveTravelMarginTooSoon() {
        feed.scrollTo(0, 480);
        scrollEvent(-20);
        advance(0);
        Rect moving = new Rect(only());
        assertTrue(moving.bottom > first.bottom + 20);
        scrollEvent(-20); // the same position may arrive again before the next frame
        advance(0);
        assertEquals(moving, only());
        advance(100);
        assertEquals(first.height(), only().height());
    }

    @Test public void stationaryTextBoxCanScrollInternally() {
        Rect before = SatrTest.onScreen(row);
        row.scrollTo(27, 0);
        assertEquals(before, SatrTest.onScreen(row));
        scrollEvent(-1);
        advance(0);
        assertEquals(first.left - 27, only().left);
        assertEquals(first.right - 27, only().right);
        row.scrollTo(54, 0);
        advance(16);
        assertEquals(first.left - 54, only().left);
    }

    @Test public void changedTextBetweenScanAndFirstMeasurementIsRediscovered() {
        service.onAccessibilityEvent(new AccessibilityEvent(AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED));
        scan.idle();
        row.setText("Hello fuck world");
        main.idle();
        advance(0);
        scan.idleFor(Duration.ofMillis(100));
        advance(0);
        only();
        assertEquals(2, new Store(service).coveredToday());
    }

    @Test public void titleChangeDoesNotUncoverAnUnchangedRow() {
        AccessibilityEvent title = new AccessibilityEvent(AccessibilityEvent.TYPE_WINDOWS_CHANGED);
        title.setWindowChanges(AccessibilityEvent.WINDOWS_CHANGE_TITLE);
        service.onAccessibilityEvent(title);
        advance(0);
        assertEquals(first, only());
    }

    @Test public void temporarilyUnavailableRootKeepsVerifiedRows() {
        shadowOf(service).setWindows(List.of(SatrTest.window(null, screen)));
        service.requestScan(0);
        scan.idle();
        advance(0);
        assertEquals(first, only());
        feed.scrollTo(0, 470);
        advance(32);
        expectCovered(30);
        row.setText("A clean row");
        advance(32);
        assertTrue(service.bars.rects.isEmpty());
    }

    private List<Rect> idleFeedWithFiveRows() {
        LinearLayout list = (LinearLayout) feed.getChildAt(0);
        for (int i = 0; i < 4; ++i) {
            TextView another = new TextView(activity);
            another.setText(i % 2 == 0 ? "مرحبا يا شرموطة كيف حالك" : "Hello shit world");
            another.setTextSize(20);
            list.addView(another, i + 2);
        }
        main.idle();
        service.requestScan(0);
        scan.idle();
        advance(2400);
        List<Rect> before = service.bars.rects;
        assertEquals(5, before.size());
        return before;
    }

    @Test public void severalRowsFollowTogetherEvenAfterTheFeedHasBeenIdle() {
        List<Rect> before = idleFeedWithFiveRows();
        feed.scrollTo(0, 560);
        advance(80);
        for (Rect r : before) {
            Rect expected = new Rect(r);
            expected.offset(0, -60);
            assertTrue(expected + " in " + service.bars.rects,
                    service.bars.rects.stream().anyMatch(b -> b.contains(expected)));
        }
        row.setText("Hello Shatha world");
        advance(16);
        assertEquals(4, service.bars.rects.size());
    }

    @Test public void singleMovingRowAmongStaticRowsRespondsWithoutScrollEvent() {
        List<Rect> before = idleFeedWithFiveRows();
        for (int i = 1; i <= 3; i++) {
            row.setTranslationY(-10 * i);
            advance(80);
            Rect expected = new Rect(first);
            expected.offset(0, -10 * i);
            assertTrue(service.bars.rects.get(0).contains(expected));
            assertEquals(before.subList(1, 5), service.bars.rects.subList(1, 5));
            advance(2300);
        }
    }

    @Test public void repeatedScansDuringMotionReuseTheLastLetterMeasurement() {
        feed.scrollTo(0, 540);
        scrollEvent(40);
        advance(0);
        int before = measures;
        service.requestScan(0);
        scan.idle();
        advance(16);
        expectCovered(-40);
        assertEquals(before, measures);
    }

    @Test public void unbindAndReconnectResumesTracking() {
        scrollEvent(50);
        service.onUnbind(new Intent());
        assertFalse(SatrService.on);
        assertTrue(service.bars.rects.isEmpty());
        service.onServiceConnected();
        assertTrue(SatrService.on);
        scan = shadowOf(service.thread.getLooper());
        track = shadowOf(service.trackingThread.getLooper());
        scan.pause();
        track.pause();
        scan.idle();
        advance(0);
        expectCovered(0);
    }

    @Test public void noRetryLoopForUnusableVideoDescriptions() {
        View video = new View(activity);
        video.setContentDescription("example video shit");
        activity.setContentView(video);
        main.idle();
        service.onAccessibilityEvent(new AccessibilityEvent(AccessibilityEvent.TYPE_WINDOWS_CHANGED));
        scan.idle();
        advance(1000);
        assertTrue(service.bars.rects.isEmpty());
        assertTrue("idle even when the description matches", scan.isIdle());
        assertTrue("no targets to track", track.isIdle());
    }

    @Test public void screenOffStopsProbingAndResumeRediscoversText() {
        service.sendBroadcast(new Intent(Intent.ACTION_SCREEN_OFF));
        main.idle();
        advance(0);
        assertTrue(service.bars.rects.isEmpty());
        int stopped = refreshes;
        advance(2000);
        assertEquals(stopped, refreshes);
        service.sendBroadcast(new Intent(Intent.ACTION_SCREEN_ON));
        main.idle();
        scan.idle();
        advance(0);
        expectCovered(0);
    }
}
