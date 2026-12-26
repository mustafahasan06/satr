package app.satr;

import android.accessibilityservice.AccessibilityService;
import android.content.pm.PackageManager;
import android.content.res.Resources;
import android.content.res.Configuration;
import android.graphics.PixelFormat;
import android.os.Handler;
import android.os.LocaleList;
import android.view.ContextThemeWrapper;
import android.view.WindowManager;
import android.view.WindowManager.LayoutParams;
import android.view.accessibility.AccessibilityNodeInfo;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.IllegalFormatException;
import java.util.List;
import java.util.Locale;

/**
 * Closes the curtain over the pages of the phone where Sater can be switched off, stopped or uninstalled, until the PIN
 * is typed or the wait is over. Only for people who chose that, and it says so on the screen. It is a hurdle, not a
 * wall: safe mode, a computer or a factory reset get around it.
 */
final class Guard {
    /** On the page: "stop", "uninstall" or "delete the data". The phone's own words for these are added at run time. */
    private static final String[] DANGER = {"فرض الايقاف", "ايقاف اجباري", "الايقاف الاجباري", "توقف اجباري", "الغاء التثبيت", "الغاء تثبيت",
        "ازالة التثبيت", "حذف التطبيق", "محو البيانات", "مسح البيانات", "محو التخزين", "مسح التخزين", "force stop", "uninstall", "clear data",
        "clear storage", "remove access", "ازالة امكانية الوصول", "forcer l'arret", "desinstaller", "effacer les donnees"};
    private static final String[] PHONE_WORDS = {"force_stop", "uninstall_text", "clear_user_data_text", "force_stop_dlg_title",
        "accessibility_service_primary_switch_title", "disable_service_title"};  // the last two hold the name: "Use Sater", "Turn off Sater?"
    private static final int DIALOG = 6;  // a window with more texts than this is a page

    private final AccessibilityService service;
    private final Handler main;
    private final List<String> names = new ArrayList<>(), descriptions = new ArrayList<>();
    private final List<String> danger = new ArrayList<>();
    private LocaleList language;
    private Gate gate;

    private static final class Page { boolean name, about, danger, both; int texts; }

    Guard(AccessibilityService s) {
        service = s;
        main = new Handler(s.getMainLooper());
    }

    /** Reads the words again when the phone's language has changed. Android does not restart the service for that. */
    private void learn() {
        LocaleList now = service.getResources().getConfiguration().getLocales();
        if (now.equals(language)) return;
        language = now;
        // The app and Android Settings can use different languages.
        names.clear();
        descriptions.clear();
        for (String tag : List.of("ar", "en")) {
            Configuration config = new Configuration();
            config.setLocale(Locale.forLanguageTag(tag));
            Resources localized = service.createConfigurationContext(config).getResources();
            names.add(fold(localized.getString(R.string.app_name)));
            descriptions.add(fold(localized.getString(R.string.service_about)));
        }
        danger.clear();
        danger.addAll(List.of(DANGER));
        try {
            Resources r = service.getPackageManager().getResourcesForApplication("com.android.settings");
            for (String word : PHONE_WORDS) {
                int id = r.getIdentifier(word, "string", "com.android.settings");
                if (id != 0) danger.add(fold(r.getString(id, service.getString(R.string.app_name))));
            }
        } catch (PackageManager.NameNotFoundException | Resources.NotFoundException | IllegalFormatException e) { /* the list above has to do */ }
        danger.removeIf(String::isEmpty);
    }

    /** Only the phone's own apps for settings, installing and the home screen matter. */
    static boolean watches(String app) {
        return app.equals("com.android.settings") || app.equals("com.miui.securitycenter") || app.equals("com.android.vending")
                || app.contains("packageinstaller") || app.contains("permissioncontroller") || app.contains("launcher") || app.equals("com.miui.home");
    }

    /** Can Sater be stopped or removed from this page? The name alone is not enough: it is in every list of apps. */
    boolean risky(AccessibilityNodeInfo root, String app) {
        learn();
        Page p = new Page();
        read(root, p);
        boolean home = app.contains("launcher") || app.equals("com.miui.home");
        return p.about || p.both || p.name && p.danger && (!home || p.texts <= DIALOG);
    }

    private void read(AccessibilityNodeInfo node, Page p) {
        if (!node.isVisibleToUser()) return;
        CharSequence raw = node.getText() != null ? node.getText() : node.getContentDescription();
        if (raw != null && raw.length() > 0) {
            String text = fold(raw);
            String words = " " + text.replaceAll("[^\\p{L}\\p{N}]+", " ") + " ";
            boolean here = false, risk = false;
            for (String name : names) here |= words.contains(" " + name + " ");
            for (String d : danger) risk |= text.contains(d);
            p.texts++;
            p.name |= here;
            p.danger |= risk;
            p.both |= here && risk;
            for (String description : descriptions) p.about |= text.contains(description);
        }
        for (int i = 0; i < node.getChildCount(); i++) {
            AccessibilityNodeInfo child = node.getChild(i);
            if (child != null) read(child, p);
        }
    }

    /** Draws the curtain or takes it away. Main thread. It can always be left with its own Back button. */
    void show(boolean on) {
        if (on == (gate != null)) return;
        WindowManager windows = service.getSystemService(WindowManager.class);
        if (!on) {
            windows.removeView(gate);
            gate = null;
            return;
        }
        gate = new Gate(new ContextThemeWrapper(service, R.style.App), () -> show(false), () -> leave(0));
        LayoutParams p = new LayoutParams(LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                LayoutParams.FLAG_NOT_FOCUSABLE | LayoutParams.FLAG_LAYOUT_IN_SCREEN | LayoutParams.FLAG_LAYOUT_NO_LIMITS, PixelFormat.TRANSLUCENT);
        p.layoutInDisplayCutoutMode = LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS;
        p.setFitInsetsTypes(0);
        windows.addView(gate, p);
    }

    /** Back closes the page itself. Home alone would leave it open for next time. */
    private void leave(int tries) {
        if (gate == null) return;
        service.performGlobalAction(tries < 2 ? AccessibilityService.GLOBAL_ACTION_BACK : AccessibilityService.GLOBAL_ACTION_HOME);
        if (tries < 2) main.postDelayed(() -> leave(tries + 1), 700);
    }

    private static String fold(CharSequence text) {
        return Normalizer.normalize(text, Normalizer.Form.NFKD).replaceAll("[\\p{M}\\p{Cf}\u0640]", "").toLowerCase(Locale.ROOT).trim();
    }
}
