package app.satr;

import android.content.Context;
import android.content.res.TypedArray;
import android.graphics.drawable.GradientDrawable;
import android.content.res.ColorStateList;
import android.util.AttributeSet;
import android.view.Gravity;
import android.view.HapticFeedbackConstants;
import android.view.View;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import java.text.NumberFormat;

/** Number keys and one dot per digit. No keyboard app sees the PIN. */
public final class Pad extends LinearLayout {
    private final LinearLayout dots;
    private final int ink, soft, accent;
    private String digits = "";
    private int length = 6;
    Runnable changed = () -> {};

    public Pad(Context c, AttributeSet attrs) {
        super(c, attrs);
        setOrientation(VERTICAL);
        setGravity(Gravity.CENTER_HORIZONTAL);
        setLayoutDirection(LAYOUT_DIRECTION_LTR);
        TypedArray a = c.obtainStyledAttributes(new int[] {android.R.attr.textColorPrimary, android.R.attr.textColorSecondary, android.R.attr.colorAccent});
        ink = a.getColor(0, 0); soft = a.getColor(1, 0); accent = a.getColor(2, 0);
        a.recycle();
        dots = new LinearLayout(c);
        dots.setAccessibilityLiveRegion(ACCESSIBILITY_LIVE_REGION_POLITE);
        addView(dots, new LayoutParams(-2, -2));
        NumberFormat number = NumberFormat.getIntegerInstance(getResources().getConfiguration().getLocales().get(0));
        for (int row = 0; row < 4; row++) {
            LinearLayout line = new LinearLayout(c);
            for (int i = 1; i <= 3; i++) {
                int n = row * 3 + i;
                View key;
                if (n == 12) key = new View(c);
                else if (n == 10) {
                    ImageView back = new ImageView(c);
                    back.setImageResource(R.drawable.backspace);
                    back.setImageTintList(ColorStateList.valueOf(ink));
                    back.setScaleType(ImageView.ScaleType.CENTER);
                    back.setContentDescription(c.getText(R.string.erase));
                    back.setOnClickListener(v -> set(digits.isEmpty() ? "" : digits.substring(0, digits.length() - 1)));
                    key = back;
                } else {
                    int digit = n % 11;
                    TextView t = new TextView(c, null, 0, R.style.Key);
                    t.setText(number.format(digit));
                    t.setOnClickListener(v -> { if (digits.length() < length) set(digits + digit); });
                    key = t;
                }
                if (n != 12) {
                    key.setBackgroundResource(R.drawable.key);
                    key.setFocusable(true);
                }
                LayoutParams size = new LayoutParams(0, getResources().getDimensionPixelSize(R.dimen.key_height), 1);
                size.setMargins(dp(5), dp(5), dp(5), dp(5));
                line.addView(key, size);
            }
            LayoutParams p = new LayoutParams(-1, -2);
            if (row == 0) p.topMargin = dp(20);
            addView(line, p);
        }
        length(6);
    }

    String digits() { return digits; }

    /** How many digits to show places for. */
    void length(int n) { length = n; set(""); }

    void clear() { set(""); }

    private void set(String next) {
        if (!digits.equals(next)) performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP);
        digits = next;
        dots.removeAllViews();
        for (int i = 0; i < length; i++) {
            ImageView dot = new ImageView(getContext());
            boolean full = i < digits.length();
            GradientDrawable circle = new GradientDrawable();
            circle.setShape(GradientDrawable.OVAL);
            if (full) circle.setColor(accent); else circle.setStroke(dp(2), soft);
            dot.setImageDrawable(circle);
            dot.setAlpha(full || i < 4 || length < 6 ? 1 : .5f);
            LayoutParams p = new LayoutParams(dp(16), dp(16));
            p.leftMargin = p.rightMargin = dp(7);
            dots.addView(dot, p);
        }
        dots.setContentDescription(getResources().getQuantityString(R.plurals.typed, digits.length(), digits.length()));
        changed.run();
    }

    private int dp(int n) { return Math.round(n * getResources().getDisplayMetrics().density); }
}
