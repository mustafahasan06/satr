package app.satr;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Rect;
import java.util.Arrays;
import java.util.Locale;
import java.util.function.LongSupplier;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;
import static org.junit.Assume.assumeTrue;

/** Run with mvn test -Dtest=OverlayBenchmarkTest -Dsater.benchmark=true after building the APK. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 36)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
public class OverlayBenchmarkTest {
    // Bind the host JVM's clock. Android's uptime is paused in these tests.
    private static final LongSupplier CLOCK = System::nanoTime;
    private static final int WARMUP = 300, SAMPLES = 600;

    @Test public void cachedTextureContainsOpaqueBlackAndCurtainAtEveryAspectRatio() {
        Rect area = new Rect();
        OverlayLayers.source(area, new Rect(0, 0, 3000, 1), false);
        Bitmap texture = Bitmap.createBitmap(area.right, area.bottom, Bitmap.Config.ARGB_8888);
        OverlayLayers.paint(new Canvas(texture));
        for (int width : new int[] {1, 44, 90, 171, 12000}) {
            Rect word = new Rect(0, 0, width, 75);
            for (boolean moving : new boolean[] {true, false}) {
                OverlayLayers.source(area, word, moving);
                assertTrue(new Rect(0, 0, texture.getWidth(), texture.getHeight()).contains(area));
                for (int x = area.left; x < area.right; ++x) {
                    for (int y = area.top; y < area.bottom; ++y) {
                        int pixel = texture.getPixel(x, y);
                        assertEquals(255, Color.alpha(pixel));
                        assertEquals(moving, pixel == Color.BLACK);
                    }
                }
            }
        }
    }

    @Test public void compareWordCovers() {
        assumeTrue("Enable with -Dsater.benchmark=true", Boolean.getBoolean("sater.benchmark"));
        Bitmap target = Bitmap.createBitmap(1080, 2340, Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(target);
        Paint curtain = new Paint(Paint.ANTI_ALIAS_FLAG), black = new Paint(0);
        black.setColor(Color.BLACK);
        Rect[] words = new Rect[24];
        for (int i = 0; i < words.length; i++) {
            int x = 32 + i * 283 % 720, y = 50 + i * 90;
            words[i] = new Rect(x, y, x + 96 + i * 53 % 212, y + 48 + i * 7 % 32);
        }
        for (int count : new int[] {1, 6, 24}) {
            long[] folds = new long[SAMPLES], solid = new long[SAMPLES];
            for (int frame = -WARMUP; frame < SAMPLES; frame++) {
                // Alternate the draw order and give both paths exactly the same scroll offset.
                for (int pass = 0; pass < 2; pass++) {
                    boolean plain = ((frame + pass) & 1) == 0;
                    int dy = frame & 63;
                    long start = CLOCK.getAsLong();
                    for (int i = 0; i < count; i++) {
                        Rect r = words[i];
                        if (plain) canvas.drawRect(r.left, r.top + dy, r.right, r.bottom + dy, black);
                        else Mask.draw(canvas, r.left, r.top + dy, r.right, r.bottom + dy, curtain);
                    }
                    long elapsed = CLOCK.getAsLong() - start;
                    if (frame >= 0) (plain ? solid : folds)[frame] = elapsed;
                    if (frame == -WARMUP) {
                        Rect r = words[count - 1];
                        int pixel = target.getPixel(r.centerX(), r.centerY() + dy);
                        assertEquals(255, Color.alpha(pixel));
                        assertEquals(plain, pixel == Color.BLACK);
                    }
                }
            }
            Arrays.sort(folds);
            Arrays.sort(solid);
            int p50 = SAMPLES / 2 - 1, p95 = SAMPLES * 95 / 100 - 1;
            System.out.printf(Locale.ROOT,
                    "Overlay raster, %d masks, us/frame p50/p95: curtain %.2f/%.2f, black %.2f/%.2f%n",
                    count, folds[p50] / 1000d, folds[p95] / 1000d, solid[p50] / 1000d, solid[p95] / 1000d);
        }
        target.recycle();
    }
}
