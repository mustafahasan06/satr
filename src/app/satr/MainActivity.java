package app.satr;

import android.Manifest;
import android.app.Activity;
import android.app.LocaleManager;
import android.app.NotificationManager;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.graphics.Insets;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.LayerDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.os.LocaleList;
import android.os.Process;
import android.os.SystemClock;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.Switch;
import android.widget.TextView;
import android.window.OnBackInvokedCallback;
import android.window.OnBackInvokedDispatcher;
import java.text.NumberFormat;
import java.util.List;

/** All screens of the app. Each is one layout; show() swaps them. */
public final class MainActivity extends Activity {
    private Store store;
    private int page;
    private boolean declinedNotifications;
    private final OnBackInvokedCallback back = this::back;
    private boolean backTaken;

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        store = new Store(this);
        getWindow().setDecorFitsSystemWindows(false);
        Watch.schedule(this);
    }

    @Override protected void onResume() {
        super.onResume();
        if (page == R.layout.setup) show(page);  // the steps may have changed outside the app
        // A page behind the lock must not stay open for whoever opens the app next. Help and about may.
        else if (page == 0 || page == R.layout.home || page != R.layout.text && page != R.layout.trial && !store.open()) start();
    }

    @Override protected void onPause() {
        if (page == R.layout.trial) this.<EditText>findViewById(R.id.try_field).setText("");
        if (page == R.layout.words) {
            LinearLayout list = findViewById(R.id.list);
            for (int i = 0; i < list.getChildCount(); i++) {
                TextView word = list.getChildAt(i).findViewById(R.id.word);
                if (word.isSelected()) wordView(word, "", false);
            }
        }
        super.onPause();
    }

    /** The screen to open with: the first question, the setup, or home. */
    private void start() { show(store.mode() == Store.NEW ? R.layout.welcome : store.ready() ? R.layout.home : R.layout.setup); }

    private void back() {
        if (page == R.layout.pin || page == R.layout.wait) show(R.layout.welcome); else start();
    }

    private void show(int layout) {
        page = layout;
        setRecentsScreenshotEnabled(layout != R.layout.words && layout != R.layout.trial);
        View root = getLayoutInflater().inflate(layout, null);
        setContentView(root);
        boolean fabric = layout == R.layout.home || layout == R.layout.welcome;
        statusBar(fabric);
        fit(root, fabric);
        takeBack(layout != R.layout.home && !(layout == R.layout.setup && !store.ready()) && !(layout == R.layout.welcome && store.mode() == Store.NEW));
        View language = findViewById(R.id.language);
        if (language != null) language.setOnClickListener(v -> {
            boolean arabic = "ar".equals(getResources().getConfiguration().getLocales().get(0).getLanguage());
            getSystemService(LocaleManager.class).setApplicationLocales(LocaleList.forLanguageTags(arabic ? "en" : "ar"));
        });
        View arrow = findViewById(R.id.back);
        if (arrow != null) arrow.setOnClickListener(v -> back());
        if (layout == R.layout.welcome) welcome();
        else if (layout == R.layout.pin) pin(null);
        else if (layout == R.layout.wait) waiting();
        else if (layout == R.layout.setup) setup(root);
        else if (layout == R.layout.home) home(root);
        else if (layout == R.layout.words) words();
        else if (layout == R.layout.trial) trial();
    }

    /** Should "back" go to the page before, or leave the app? */
    private void takeBack(boolean take) {
        if (take == backTaken) return;
        if (take) getOnBackInvokedDispatcher().registerOnBackInvokedCallback(OnBackInvokedDispatcher.PRIORITY_DEFAULT, back);
        else getOnBackInvokedDispatcher().unregisterOnBackInvokedCallback(back);
        backTaken = take;
    }

    private void statusBar(boolean dark) {
        int light = WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS;
        getWindow().getDecorView().getWindowInsetsController().setSystemBarsAppearance(
                !dark && getResources().getBoolean(R.bool.light) ? light : 0, light);
        findViewById(android.R.id.content).setForeground(null);
    }

    /** The viewport shrinks for the keyboard. Wide and landscape screens keep a readable measure. */
    static void fit(View root, boolean fabric) {
        int max = Math.round(560 * root.getResources().getDisplayMetrics().density);
        root.setOnApplyWindowInsetsListener((v, in) -> {
            Insets bars = in.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout() | WindowInsets.Type.ime());
            int width = v.getResources().getDisplayMetrics().widthPixels;
            int extra = Math.max(0, (width - bars.left - bars.right - max) / 2);
            ViewGroup.MarginLayoutParams m = (ViewGroup.MarginLayoutParams) v.getLayoutParams();
            m.setMargins(bars.left + extra, bars.top, bars.right + extra, bars.bottom);
            v.setLayoutParams(m);
            if (fabric && v.getParent() instanceof FrameLayout frame) {
                LayerDrawable strip = new LayerDrawable(new Drawable[] {new ColorDrawable(v.getContext().getColor(R.color.silk))});
                strip.setLayerHeight(0, bars.top);
                strip.setLayerGravity(0, Gravity.TOP);
                frame.setForeground(strip);
            }
            return WindowInsets.CONSUMED;
        });
        root.requestApplyInsets();
    }

    /** Runs the action now, or after the PIN or the wait if the phone is protected. */
    private void guard(Runnable action) {
        if (store.open()) { action.run(); return; }
        FrameLayout window = findViewById(android.R.id.content);
        View behind = window.getChildAt(0);
        behind.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
        Gate[] gate = new Gate[1];
        gate[0] = new Gate(this, () -> {
            window.removeView(gate[0]);
            behind.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_AUTO);
            takeBack(false);
            action.run();
        }, this::start);
        window.addView(gate[0]);
        takeBack(true);
    }

    private void welcome() {
        findViewById(R.id.child).setOnClickListener(v -> show(R.layout.pin));
        findViewById(R.id.self).setOnClickListener(v -> show(R.layout.wait));
    }

    /** Asks for a new PIN twice. first is the PIN typed the first time, or null. */
    private void pin(String first) {
        Pad pad = findViewById(R.id.pad);
        TextView next = findViewById(R.id.next);
        next.setText(first == null ? R.string.next : R.string.save_pin);
        pad.length(first == null ? 6 : first.length());
        this.<TextView>findViewById(R.id.title).setText(first == null ? R.string.pin_title : R.string.pin_again);
        this.<TextView>findViewById(R.id.text).setText(first == null ? R.string.pin_text : R.string.pin_confirm_text);
        pad.changed = () -> { next.setEnabled(pad.digits().length() >= (first == null ? 4 : first.length())); next.setAlpha(next.isEnabled() ? 1 : .45f); };
        pad.clear();
        next.setOnClickListener(v -> {
            String typed = pad.digits();
            if (first == null) pin(typed);
            else if (first.equals(typed)) { store.child(typed); chosen(); }
            else { pin(null); this.<TextView>findViewById(R.id.text).setText(R.string.pin_differs); }
        });
    }

    private void waiting() {
        LinearLayout list = findViewById(R.id.list);
        for (int minutes : new int[] {0, 10, 60, 24 * 60}) {
            TextView choice = (TextView) getLayoutInflater().inflate(R.layout.choice, list, false);
            choice.setText(Gate.wait(this, minutes));
            choice.setOnClickListener(v -> { store.self(minutes); chosen(); });
            list.addView(choice);
        }
    }

    private void chosen() {
        store.open(10);  // time to finish the setup without meeting the lock
        start();
    }

    private void setup(View root) {
        boolean on = running();
        recheck(root, on);
        LinearLayout list = findViewById(R.id.list);
        boolean xiaomi = "Xiaomi".equalsIgnoreCase(android.os.Build.MANUFACTURER);
        boolean notify = getSystemService(NotificationManager.class).areNotificationsEnabled();
        findViewById(R.id.back).setVisibility(store.ready() ? View.VISIBLE : View.GONE);
        step(list, on, R.drawable.access, R.string.step_service,
                Setup.enabled(this) ? R.string.stuck_text : R.string.step_service_text,
                R.string.step_service_button, () -> Setup.openService(this));
        step(list, notify, R.drawable.bell, R.string.step_notify, R.string.step_notify_text,
                declinedNotifications ? R.string.notification_settings : R.string.step_notify_button, () -> {
                    if (declinedNotifications) Setup.openNotifications(this);
                    else requestPermissions(new String[] {Manifest.permission.POST_NOTIFICATIONS}, 1);
                });
        if (xiaomi) step(list, store.battery(), R.drawable.battery, R.string.step_xiaomi, R.string.step_xiaomi_text,
                R.string.step_xiaomi_button, () -> { store.battery(true); Setup.openAppInfo(this); });
        this.<TextView>findViewById(R.id.title).setText(on ? R.string.setup_done : R.string.setup_title);
        this.<TextView>findViewById(R.id.text).setText(on ? R.string.setup_done_text : R.string.setup_text);
        TextView finish = findViewById(R.id.finish);
        finish.setText(on ? R.string.start : R.string.later);
        if (on) {
            finish.setBackgroundResource(R.drawable.button);
            finish.setTextColor(getColor(R.color.onbutton));
        }
        finish.setOnClickListener(v -> { store.ready(true); show(R.layout.home); });
    }

    private void step(LinearLayout list, boolean done, int icon, int title, int detail, int action, Runnable run) {
        View step = getLayoutInflater().inflate(R.layout.step, list, false);
        step.<ImageView>findViewById(R.id.step_icon).setImageResource(icon);
        step.<TextView>findViewById(R.id.title).setText(title);
        boolean service = title == R.string.step_service;
        TextView text = step.findViewById(R.id.text);
        boolean reviewed = done && title == R.string.step_xiaomi;
        text.setText(reviewed ? R.string.reviewed : detail);
        text.setVisibility(done && !reviewed ? View.GONE : View.VISIBLE);
        step.findViewById(R.id.done).setVisibility(done && !reviewed ? View.VISIBLE : View.GONE);
        if (!done) {
            TextView button = step.findViewById(R.id.button);
            if (!service) {
                button.setBackgroundResource(R.drawable.subtle);
                button.setTextColor(getColor(R.color.accent));
            }
            button.setVisibility(View.VISIBLE);
            button.setText(action);
            button.setOnClickListener(v -> run.run());
            if (service) {
                View help = step.findViewById(R.id.help), instructions = step.findViewById(R.id.instructions);
                help.setVisibility(View.VISIBLE);
                help.setOnClickListener(v -> instructions.setVisibility(instructions.isShown() ? View.GONE : View.VISIBLE));
                step.findViewById(R.id.app_info).setOnClickListener(v -> Setup.openAppInfo(this));
            }
        }
        list.addView(step);
    }

    private void home(View root) {
        boolean on = running();
        recheck(root, on);
        this.<TextView>findViewById(R.id.off_text).setText(Setup.enabled(this) ? R.string.stuck_text : R.string.off_text);
        View curtain = findViewById(R.id.curtain);
        curtain.setBackgroundResource(on ? R.drawable.art_active : R.drawable.art_paused);
        if (!on) curtain.setPadding(curtain.getPaddingLeft(), curtain.getPaddingTop(), curtain.getPaddingRight(),
                Math.round(getResources().getDisplayMetrics().density * 72));
        findViewById(R.id.on).setVisibility(on ? View.VISIBLE : View.GONE);
        findViewById(R.id.off).setVisibility(on ? View.GONE : View.VISIBLE);
        findViewById(R.id.offline_note).setVisibility(on ? View.VISIBLE : View.GONE);
        findViewById(R.id.try_it).setOnClickListener(v -> show(R.layout.trial));
        int today = store.coveredToday();
        TextView count = findViewById(R.id.count);
        count.setText(number(today));
        if (today >= 1000 || getResources().getConfiguration().fontScale > 1.3f) {
            LinearLayout row = (LinearLayout) count.getParent();
            row.setOrientation(LinearLayout.VERTICAL);
            TextView label = findViewById(R.id.count_text);
            label.setLayoutParams(new LinearLayout.LayoutParams(-1, -2));
            count.setTextSize(32);
        }
        this.<TextView>findViewById(R.id.count_text).setText(getResources().getQuantityText(R.plurals.covered, today));
        findViewById(R.id.turn_on).setOnClickListener(v -> show(R.layout.setup));

        int words = store.words().size();
        this.<TextView>findViewById(R.id.words_count).setText(words == 0 ? "" : number(words));
        findViewById(R.id.words).setOnClickListener(v -> guard(() -> show(R.layout.words)));
        Switch strict = findViewById(R.id.strict);
        strict.setChecked(store.strict());
        findViewById(R.id.strict_row).setOnClickListener(v -> strict.performClick());
        strict.setOnCheckedChangeListener((v, want) -> {  // not a click listener: sliding the switch is not a click
            if (want == store.strict()) return;
            if (want) strict(true);
            else { strict.setChecked(true); guard(() -> { strict(false); strict.setChecked(false); }); }
        });
        this.<TextView>findViewById(R.id.lock_kind).setText(store.mode() == Store.CHILD ? getText(R.string.lock_pin) : Gate.wait(this, store.waitMinutes()));
        findViewById(R.id.lock).setOnClickListener(v -> guard(() -> show(R.layout.welcome)));
        findViewById(R.id.help).setOnClickListener(v -> text(R.string.help, getText(R.string.help_text)));
        findViewById(R.id.about).setOnClickListener(v -> text(R.string.about, getText(R.string.about_text)));
    }

    private boolean running() {
        return SatrService.on || Setup.enabled(this) && SystemClock.uptimeMillis() - Process.getStartUptimeMillis() < 4000;  // Android starts the service a moment after the app
    }

    /** Keeps what the page says about the service true while it is open. */
    private void recheck(View root, boolean shown) {
        root.postDelayed(() -> {
            if (!root.isAttachedToWindow() || !isResumed()) return;
            if (running() != shown) show(page); else recheck(root, shown);
        }, 1000);
    }

    private void strict(boolean on) { store.strict(on); SatrService.reload(); }

    private void words() {
        LinearLayout list = findViewById(R.id.list);
        EditText field = findViewById(R.id.field);
        List<String> words = store.words();
        findViewById(R.id.empty).setVisibility(words.isEmpty() ? View.VISIBLE : View.GONE);
        list.setVisibility(words.isEmpty() ? View.GONE : View.VISIBLE);
        for (String word : words) {
            View row = getLayoutInflater().inflate(R.layout.word, list, false);
            TextView text = row.findViewById(R.id.word);
            wordView(text, word, false);
            text.setOnClickListener(v -> wordView(text, word, !text.isSelected()));
            row.findViewById(R.id.delete).setOnClickListener(v -> { words.remove(word); save(words); });
            list.addView(row);
        }
        field.setOnEditorActionListener((v, action, event) ->
                action == EditorInfo.IME_ACTION_DONE && findViewById(R.id.add).performClick());
        findViewById(R.id.add).setOnClickListener(v -> {
            String word = field.getText().toString().trim().replaceAll("\\s+", " ");
            if (Rules.usable(word)) { words.remove(word); words.add(0, word); save(words); }
            else field.setError(getString(R.string.word_too_short));
        });
    }

    private void save(List<String> words) {
        store.words(words);
        SatrService.reload();
        getSystemService(InputMethodManager.class).hideSoftInputFromWindow(getWindow().getDecorView().getWindowToken(), 0);
        show(R.layout.words);
    }

    private void text(int title, CharSequence body) {
        show(R.layout.text);
        this.<TextView>findViewById(R.id.title).setText(title);
        this.<TextView>findViewById(R.id.text).setText(body);
        View code = findViewById(R.id.code);
        code.setVisibility(title == R.string.about ? View.VISIBLE : View.GONE);
        code.setOnClickListener(v -> open(new Intent(Intent.ACTION_VIEW, Uri.parse("https://github.com/mustafahasan06/satr"))));
    }

    private void open(Intent intent) {
        try { startActivity(intent); } catch (ActivityNotFoundException e) { /* no browser on this phone */ }
    }

    @Override public void onRequestPermissionsResult(int request, String[] names, int[] granted) {
        super.onRequestPermissionsResult(request, names, granted);
        if (request == 1 && granted.length > 0) {
            declinedNotifications = granted[0] != android.content.pm.PackageManager.PERMISSION_GRANTED;
            if (page == R.layout.setup) show(page);
        }
    }

    private String number(int n) { return NumberFormat.getIntegerInstance(getResources().getConfiguration().getLocales().get(0)).format(n); }

    private void wordView(TextView text, String word, boolean revealed) {
        text.setSelected(revealed);
        text.setText(revealed ? word : Mask.hidden());
        text.setCompoundDrawablesRelativeWithIntrinsicBounds(revealed ? R.drawable.hide_word : R.drawable.show_word, 0, 0, 0);
        text.setContentDescription(revealed ? getString(R.string.revealed_word, word) : getText(R.string.covered_word));
    }

    /** A separate matcher keeps test input out of the service cache and daily counter. */
    private void trial() {
        EditText field = findViewById(R.id.try_field);
        TextView result = findViewById(R.id.result);
        Matcher matcher = Matcher.load(this, store);
        result.setText(R.string.preview_empty);
        field.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {}
            @Override public void afterTextChanged(Editable input) {
                if (input.length() == 0) {
                    result.setText(R.string.preview_empty);
                    matcher.clearCache();
                } else {
                    String sample = input.toString();
                    result.setText(Mask.preview(sample, matcher.find(sample)));
                }
            }
        });
    }
}
