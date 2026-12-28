package app.satr;

import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.LinearGradient;
import android.graphics.Shader;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.style.ReplacementSpan;

/** A pleated curtain. Paint every pixel of the word, without covering its neighbours. */
final class Mask extends ReplacementSpan {
    private static final Shader FOLDS = new LinearGradient(0, 0, 1, 0,
            new int[] {0xFF192443, 0xFF30487B, 0xFF4C66A5, 0xFF32477F, 0xFF192443},
            null, Shader.TileMode.REPEAT);

    static final int MAX_FOLDS = 24;

    static int folds(float width, float height) {
        return Math.max(2, Math.min(MAX_FOLDS, Math.round(width * 2 / height)));
    }

    static void draw(Canvas canvas, float l, float t, float r, float b, Paint paint) {
        if (r <= l || b <= t) return;
        int saved = paint.getColor();
        Paint.Style style = paint.getStyle();
        Shader shader = paint.getShader();
        int folds = folds(r - l, b - t);
        int save = canvas.save();
        canvas.translate(l, t);
        canvas.scale((r - l) / folds, b - t);
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(0xFF26365E);
        paint.setShader(FOLDS);
        canvas.drawRect(0, 0, folds, 1, paint);
        paint.setShader(null);
        if (b - t >= 8) {
            paint.setColor(0xFFF3BD66);
            canvas.drawRect(0, 0, folds, .06f, paint);
            paint.setColor(0xFFE86872);
            canvas.drawRect(0, .82f, folds, .92f, paint);
        }
        canvas.restoreToCount(save);
        paint.setColor(saved);
        paint.setShader(shader);
        paint.setStyle(style);
    }

    static CharSequence hidden() {
        SpannableStringBuilder s = new SpannableStringBuilder("•••");
        s.setSpan(new Mask(), 0, s.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        return s;
    }

    static CharSequence preview(String text, int[] ranges) {
        SpannableStringBuilder s = new SpannableStringBuilder();
        int pos = 0;
        for (int i = 0; i < ranges.length; i += 2) {
            s.append(text, pos, ranges[i]).append(hidden());
            pos = ranges[i + 1];
        }
        return s.append(text, pos, text.length());
    }

    @Override public int getSize(Paint p, CharSequence text, int start, int end, Paint.FontMetricsInt fm) {
        if (fm != null) p.getFontMetricsInt(fm);
        return Math.round(p.getTextSize() * 3);
    }

    @Override public void draw(Canvas c, CharSequence text, int start, int end, float x, int top, int y, int bottom, Paint p) {
        draw(c, x, y - p.getTextSize() * .87f, x + getSize(p, text, start, end, null), y + p.getTextSize() * .22f, p);
    }
}
