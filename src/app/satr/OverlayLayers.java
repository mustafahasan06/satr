package app.satr;

import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.view.AttachedSurfaceControl;
import android.view.Surface;
import android.view.SurfaceControl;
import android.view.SurfaceControl.Transaction;
import java.util.List;

/** Small reusable children of the accessibility overlay. Only the main thread touches them. */
final class OverlayLayers {
    // Keep the number of surfaces bounded even on a page full of matches.
    private static final int LIMIT = 4;
    private static final int TILE = 32, HEIGHT = 64, TOP = 24;
    private static final int WIDTH = TILE * Mask.MAX_FOLDS;
    private final SurfaceControl[] layers = new SurfaceControl[LIMIT];
    private final Surface[] surfaces = new Surface[LIMIT];
    private final Rect crop = new Rect();
    private int showing;
    private boolean failed;

    /** Return how many leading bars are handled here. The View draws the rest. */
    int show(AttachedSurfaceControl root, List<Rect> bars, boolean moving, int x, int y) {
        if (failed || (showing == 0 && bars.isEmpty())) return 0;
        int count = root == null ? 0 : Math.min(LIMIT, bars.size());
        try (Transaction tx = new Transaction()) {
            for (int i = 0; i < count; ++i) {
                if (layers[i] == null) attach(root, i);
                SurfaceControl layer = layers[i];
                Rect bar = bars.get(i);
                source(crop, bar, moving);
                float sx = bar.width() / (float) crop.width();
                float sy = bar.height() / (float) crop.height();
                tx.setCrop(layer, crop).setScale(layer, sx, sy)
                        .setPosition(layer, bar.left - x, bar.top - y - crop.top * sy);
                if (i >= showing) tx.setVisibility(layer, true);
            }
            for (int i = count; i < showing; ++i) tx.setVisibility(layers[i], false);
            tx.apply();
            showing = count;
            return count;
        } catch (RuntimeException | UnsatisfiedLinkError unavailable) {
            // An OEM can reject a child layer or run out of graphics resources.
            release();
            failed = true;
            return 0;
        }
    }

    // Black and pleats share a single texture. Switching styles and moving the
    // mask are one compositor update, with no wait for a new window buffer.
    static void source(Rect crop, Rect bar, boolean moving) {
        if (moving) crop.set(0, 0, 16, 16);
        else crop.set(0, TOP, TILE * Mask.folds(bar.width(), bar.height()), TOP + HEIGHT);
    }

    static void paint(Canvas canvas) {
        canvas.drawColor(Color.BLACK);
        Mask.draw(canvas, 0, TOP, WIDTH, TOP + HEIGHT, new Paint(Paint.ANTI_ALIAS_FLAG));
    }

    private void attach(AttachedSurfaceControl root, int i) {
        SurfaceControl layer = layers[i] = new SurfaceControl.Builder().setName("Sater mask")
                .setBufferSize(WIDTH, TOP + HEIGHT).setFormat(PixelFormat.RGBA_8888)
                .setOpaque(true).setHidden(true).build();
        if (!layer.isValid()) throw new IllegalStateException("Invalid mask surface");
        Surface surface = surfaces[i] = new Surface(layer);
        Canvas canvas = surface.lockCanvas(null);
        try {
            paint(canvas);
        } finally {
            surface.unlockCanvasAndPost(canvas);
        }
        try (Transaction tx = root.buildReparentTransaction(layer)) {
            if (tx == null) throw new IllegalStateException("Overlay surface unavailable");
            tx.setLayer(layer, 1 + i).apply();
        }
    }

    void release() {
        for (int i = 0; i < LIMIT; ++i) {
            SurfaceControl layer = layers[i];
            if (layer == null) continue;
            try (Transaction tx = new Transaction()) {
                if (layer.isValid()) tx.setVisibility(layer, false).reparent(layer, null).apply();
            } catch (RuntimeException | UnsatisfiedLinkError ignored) {
                // The window may already have been removed.
            } finally {
                if (surfaces[i] != null) surfaces[i].release();
                surfaces[i] = null;
                layer.release();
                layers[i] = null;
            }
        }
        showing = 0;
        failed = false;
    }
}
