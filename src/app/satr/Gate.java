package app.satr;

import android.content.Context;
import android.text.format.DateUtils;
import android.view.LayoutInflater;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.TextView;

/** The lock screen for protected changes. It opens with the PIN, or after the chosen wait. */
final class Gate extends FrameLayout {
    private final Store store;
    private final Runnable opened;
    private final Runnable tick = this::update;
    private final TextView text, time;
    private final View start, keep;
    private final Pad pad;

    /** opened runs once it may be passed, back when the user turns around. c must have the app's theme. */
    Gate(Context c, Runnable opened, Runnable back) {
        super(c);
        this.opened = opened;
        store = new Store(c);
        LayoutInflater.from(c).inflate(R.layout.gate, this);
        setBackgroundColor(c.getColor(R.color.ground));
        setClickable(true);  // nothing behind it may be touched
        text = findViewById(R.id.text);
        time = findViewById(R.id.time);
        start = findViewById(R.id.start);
        keep = findViewById(R.id.keep);
        pad = findViewById(R.id.pad);
        boolean child = store.mode() == Store.CHILD;
        if (!child) this.<android.widget.ImageView>findViewById(R.id.gate_icon).setImageResource(R.drawable.timer);
        int title = child ? R.string.gate_child : R.string.gate_self;
        this.<TextView>findViewById(R.id.title).setText(title);
        setAccessibilityPaneTitle(c.getText(title));  // screen readers say it when the lock appears
        pad.setVisibility(child ? VISIBLE : GONE);
        pad.length(store.pinLength());
        pad.changed = () -> {
            if (pad.digits().length() < store.pinLength() || store.blocked() > 0) return;
            if (store.check(pad.digits())) open(); else { pad.clear(); update(); if (store.blocked() == 0) text.setText(R.string.wrong_pin); }
        };
        start.setOnClickListener(v -> { store.startWaiting(); update(); });
        keep.setOnClickListener(v -> { store.stopWaiting(); back.run(); });
        findViewById(R.id.back).setOnClickListener(v -> back.run());
        MainActivity.fit(getChildAt(0), false);
    }

    private void open() {
        if (!isAttachedToWindow()) return;
        removeCallbacks(tick);
        store.stopWaiting();
        store.open(5);
        opened.run();
    }

    private void update() {
        removeCallbacks(tick);
        if (store.mode() == Store.CHILD) {
            long blocked = store.blocked();
            pad.setVisibility(blocked > 0 ? GONE : VISIBLE);
            time.setVisibility(blocked > 0 ? VISIBLE : GONE);
            text.setText(blocked > 0 ? R.string.blocked : R.string.gate_child_text);
            time.setText(clock(blocked));
            if (blocked > 0) postDelayed(tick, 1000);
            return;
        }
        long left = store.waiting();
        if (left == 0) { post(this::open); return; }  // not now: this may run while the view is being added
        boolean running = left > 0;
        text.setText(getResources().getString(running ? R.string.gate_waiting : R.string.gate_self_text, wait(getContext(), store.waitMinutes())));
        time.setVisibility(running ? VISIBLE : GONE);
        if (running) time.setText(clock(left));
        start.setVisibility(running ? GONE : VISIBLE);
        keep.setVisibility(running ? VISIBLE : GONE);
        if (running) postDelayed(tick, 1000);
    }

    @Override protected void onAttachedToWindow() { super.onAttachedToWindow(); requestApplyInsets(); }

    @Override protected void onDetachedFromWindow() { removeCallbacks(tick); super.onDetachedFromWindow(); }

    /** Counts only while someone can see it. A wait that ends unseen stays finished until the user comes back. */
    @Override protected void onWindowVisibilityChanged(int visible) {
        super.onWindowVisibilityChanged(visible);
        if (visible == VISIBLE) update(); else removeCallbacks(tick);
    }

    private static String clock(long ms) { return DateUtils.formatElapsedTime((ms + 999) / 1000); }

    static CharSequence wait(Context c, int minutes) {
        return c.getText(minutes == 0 ? R.string.wait_none : minutes == 10 ? R.string.wait_10 : minutes == 60 ? R.string.wait_60 : R.string.wait_day);
    }
}
