package app.satr;

import static org.junit.Assert.*;
import static org.robolectric.Shadows.shadowOf;

import android.app.Activity;
import android.content.Context;
import android.graphics.*;
import android.graphics.fonts.Font;
import android.os.Bundle;
import android.os.Parcel;
import android.view.*;
import android.view.accessibility.*;
import android.widget.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.*;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.android.controller.ServiceController;
import org.robolectric.annotation.*;
import org.robolectric.shadow.api.Shadow;
import org.robolectric.shadows.*;

/** Runs the app on Android 16's own text and view code. Only the link between apps is simulated. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 36, qualifiers = "w411dp-h891dp-xxhdpi", shadows = {SatrTest.Node.class, SatrTest.Window.class})
@GraphicsMode(GraphicsMode.Mode.NATIVE)
public class SatrTest {
    static final Map<AccessibilityNodeInfo, View> VIEWS = Collections.synchronizedMap(new IdentityHashMap<>());

    // Android answers both clients on the other app's UI thread. Robolectric calls this
    // shadow directly on the requesting threads, so serialize access to the real views.
    static AccessibilityNodeInfo node(View v) {
        synchronized (VIEWS) {
            AccessibilityNodeInfo n = v.createAccessibilityNodeInfo();
            VIEWS.put(n, v);
            return n;
        }
    }

    /** Answers like another app would: from its real views. */
    @Implements(AccessibilityNodeInfo.class)
    public static class Node extends ShadowAccessibilityNodeInfo {
        @RealObject AccessibilityNodeInfo real;
        @Implementation protected int getChildCount() { return VIEWS.get(real) instanceof ViewGroup g ? g.getChildCount() : 0; }
        @Implementation protected AccessibilityNodeInfo getChild(int i) { return node(((ViewGroup) VIEWS.get(real)).getChildAt(i)); }
        @Implementation protected boolean refresh() {
            synchronized (VIEWS) { VIEWS.get(real).onInitializeAccessibilityNodeInfo(real); }
            return true;
        }
        @Implementation protected boolean refreshWithExtraData(String key, Bundle args) {
            synchronized (VIEWS) {
                refresh();
                VIEWS.get(real).addExtraDataToAccessibilityNodeInfo(real, key, args);
            }
            Parcel p = Parcel.obtain();  // between real apps the answer travels as bytes, which changes its Java type
            p.writeBundle(real.getExtras());
            p.setDataPosition(0);
            Bundle copy = p.readBundle(getClass().getClassLoader());
            real.getExtras().clear();
            real.getExtras().putAll(copy);
            return true;
        }
    }

    @Implements(AccessibilityWindowInfo.class)
    public static class Window extends ShadowAccessibilityWindowInfo {
        View root; Region region = new Region();
        @Implementation protected AccessibilityNodeInfo getRoot(int flags) {
            if (root == null) return null;
            AccessibilityNodeInfo info = node(root);
            if (!(root.getContext() instanceof MainActivity)) info.setPackageName("test.other.app");
            return info;
        }
        @Implementation protected void getRegionInScreen(Region out) { out.set(region); }
    }

    static AccessibilityWindowInfo window(View root, Rect region) {
        AccessibilityWindowInfo w = new AccessibilityWindowInfo();
        Window s = Shadow.extract(w);
        s.setType(AccessibilityWindowInfo.TYPE_APPLICATION);
        s.setActive(true);
        s.root = root;
        s.region = new Region(region);
        return w;
    }

    /** Text drawn by hand, as Instagram and others do: Android knows the text but not where its letters are. */
    static class Painted extends View {
        final String text;
        Painted(Context c, String text) { super(c); this.text = text; }
        @Override public void onInitializeAccessibilityNodeInfo(AccessibilityNodeInfo i) { super.onInitializeAccessibilityNodeInfo(i); i.setText(text); }
        @Override protected void onDraw(Canvas c) { Paint p = new Paint(); p.setTextSize(48); c.drawText(text, 0, 60, p); }
    }

    static String section(String source, String name) {
        int at = source.indexOf(name + " = \"\"\"") + name.length() + 6;
        return source.substring(at, source.indexOf("\"\"\"", at));
    }

    @Test public void words() throws Exception {
        Matcher m = new Matcher(new Font.Builder(RuntimeEnvironment.getApplication().getAssets(), "Sater.ttf").build(), rules("", false));
        String cases = Files.readString(Paths.get("tools/test.py"));  // the same lists the font is tested with
        List<String> wrong = new ArrayList<>();
        String[] hide = section(cases, "HIDE").trim().split("\\s+"), show = section(cases, "SHOW").trim().split("\\s+");
        assertTrue(hide.length > 80 && show.length > 120);
        for (String w : hide) if (!Arrays.equals(m.find(w), new int[] {0, w.length()})) wrong.add(w);
        for (String w : show) if (m.find(w).length > 0) wrong.add(w);
        for (String w : new String[] {"f u c k", "S H I T", "ك س م ك", "ا ح ا", "ش ر م و ط", "\u200eكس\u200f", "ك\u200bس", "fu\u200dck"})
            if (!Arrays.equals(m.find(w), new int[] {0, w.length()})) wrong.add(w);
        for (String w : new String[] {"", " ", "a b c", "أ ب ت", "😀", "😀 👍🏽 ❤️", "1 2 3 4", "ص ب ا ح", "I a m", "\u200e"}) if (m.find(w).length > 0) wrong.add(w);
        assertArrayEquals(new int[] {4, 11, 12, 14}, m.find("you f u c k كس hello"));
        assertEquals(List.of(), wrong);
    }

    @Test public void bars() throws Exception {
        Activity a = Robolectric.buildActivity(Activity.class).setup().visible().get();
        LinearLayout list = new LinearLayout(a);
        list.setOrientation(LinearLayout.VERTICAL);
        ScrollView scroll = new ScrollView(a);
        scroll.addView(list);
        String[] texts = {"Hello, what the fuck is this shit?", "مرحبا يا شرموطة كيف حالك اليوم", "صباح الخير يا شذى  ·  Hi, Shatha", "f u c k you",
            "تعليق طويل على أكثر من سطر واحد حتى نرى أين تقع الكلمة ثم يا كس امك وبعدها كلام عادي 5ara w a7a ya zalameh",
            "كســـمك و طِيزك 😀 والشرموطة", "Scunthorpe class كسرى خرائط"};
        for (String t : texts) { TextView v = new TextView(a); v.setText(t); v.setTextSize(20); v.setPadding(30, 24, 30, 24); list.addView(v); }
        Painted painted = new Painted(a, "painted shit"), clean = new Painted(a, "painted hello");
        list.addView(painted, 700, 90); list.addView(clean, 700, 90);
        ImageView avatar = new ImageView(a);
        Button connect = new Button(a);
        View video = new View(a), label = new View(a);  // some apps give their text only as a description
        video.setContentDescription("video: shit happens"); label.setContentDescription("shit happens"); avatar.setContentDescription("شرموطة"); connect.setContentDescription("Invite شرموطة to connect");
        list.addView(avatar, 200, 120); list.addView(connect, 200, 120); list.addView(label, 500, 80);
        EditText password = new EditText(a); password.setInputType(0x81); password.setText("fuck"); list.addView(password);
        list.addView(video, 1080, 1500);
        list.addView(new View(a), 10, 3000);
        a.setContentView(scroll);
        shadowOf(android.os.Looper.getMainLooper()).idle();

        ServiceController<SatrService> c = Robolectric.buildService(SatrService.class).create();
        SatrService s = c.get();
        View root = a.getWindow().getDecorView();
        Rect screen = new Rect(0, 0, root.getWidth(), root.getHeight());
        shadowOf(s).setWindows(List.of(window(root, screen)));
        s.onServiceConnected();
        settle(s);
        shot(root, s, "bars.png");
        Bitmap sample = Bitmap.createBitmap(root.getWidth(), onScreen(list.getChildAt(2)).bottom, Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(sample);
        root.draw(canvas);
        s.bars.draw(canvas);
        save(sample, "build/service-preview.png");
        List<Rect> before = s.bars.rects;
        // fuck, shit, شرموطة, "f u c k", then كس 5ara a7a, then three words the painted box and the label. Nothing on the photo and the button
        assertEquals(before.toString(), 1 + 1 + 1 + 1 + 3 + 3 + 1 + 1, before.size());
        assertTrue("painted text is covered whole", before.contains(onScreen(painted)));
        assertTrue(before.contains(onScreen(label)));
        for (Rect r : before) assertTrue(r + " is not a word", r.height() <= 120 && r.width() <= 700 && r.width() > 20);
        // Each bar of real text must sit exactly on its word.
        TextView first = (TextView) list.getChildAt(0);
        int x = onScreen(first).left + first.getTotalPaddingLeft(), at = texts[0].indexOf("fuck");
        assertEquals(x + first.getLayout().getPrimaryHorizontal(at), before.get(0).left, 2);
        assertEquals(x + first.getLayout().getPrimaryHorizontal(at + 4), before.get(0).right, 2);

        // Scrolling: bars follow without a new scan.
        scroll.scrollTo(0, 150);
        s.onAccessibilityEvent(new AccessibilityEvent(AccessibilityEvent.TYPE_VIEW_SCROLLED));
        settle(s);
        Rect moved = new Rect(before.get(3)); moved.offset(0, -150);
        assertTrue(moved + " in " + s.bars.rects, s.bars.rects.contains(moved));

        // The text of a row changes to something clean: its bars go away.
        scroll.scrollTo(0, 0);
        first.setText("all clean now");
        s.onAccessibilityEvent(new AccessibilityEvent(AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED));
        settle(s);
        assertEquals(before.size() - 2, s.bars.rects.size());

        // A window in front, such as the notification shade, hides the bars behind it.
        View shade = new View(a);
        shadowOf(s).setWindows(List.of(window(shade, screen), window(root, screen)));
        s.onAccessibilityEvent(new AccessibilityEvent(AccessibilityEvent.TYPE_WINDOWS_CHANGED));
        settle(s);
        assertEquals(List.of(), s.bars.rects);
        assertFalse(SatrService.stats.isEmpty());
        c.destroy();
        assertFalse(SatrService.on);
    }

    static Rules rules(String list, boolean strict, String... own) throws IOException {
        return new Rules(new ByteArrayInputStream(list.getBytes(StandardCharsets.UTF_8)), strict, List.of(own));
    }

    static String covered(Rules r, String text) {
        StringBuilder out = new StringBuilder(text);
        r.find(text, (from, to) -> { for (int i = from; i < to; i++) out.setCharAt(i, '#'); });
        return out.toString();
    }

    @Test public void phrases() throws Exception {
        String list = "# note\nابن/بنت كلب/كلاب\nيلعن/انعل ابو~/ام~\nيا كلب\nyel3an abouk\n? حمار~\n? ساف/حقير*\n? عير\n! بعير/العزى\n";
        Rules r = rules(list, false, "يا فاشل", "zift", "butt", "god", "10x", "يا ابن الحمار", "sh!t", "you're dumb");
        String[][] cases = {
            {"يا ابن الكلب روح", "يا ######### روح"}, {"وابن كلب", "########"}, {"إبنُ الكَلْبِ", "#############"}, {"#ابن_الكلب", "##########"},
            {"يابن الكلب", "##########"}, {"يا كلبببب", "#########"}, {"يافاشل", "######"}, {"الابن والكلب", "الابن والكلب"},
            {"عندي ابن، كلب، وقطة", "عندي ابن، كلب، وقطة"}, {"بنت\nكلب", "بنت\nكلب"}, {"but no butt, buttt", "but no ####, #####"}, {"good goood zifffft", "good ##### #######"}, {"100x 10x", "100x ###"}, {"يابن الحمار، ياابن الحمار", "###########، ############"}, {"sh!t", "####"}, {"you're dumb", "###########"},
            {"ابن خالي والكلب", "ابن خالي والكلب"}, {"ابن. ثم سطر جديد: كلب", "ابن. ثم سطر جديد: كلب"}, {"ابن كلبي", "ابن كلبي"},
            {"الله يلعن ابوكم", "الله ##########"}, {"بنت كلاب", "########"}, {"انعل امك", "########"}, {"يا كلب وكلب", "###### وكلب"}, {"ياكلب", "#####"}, {"yel3an abouk ya", "############ ya"}, {"الحمار حيوان", "الحمار حيوان"},
            {"أنت يا فاشلة", "أنت ########"}, {"أنت يا فاشل", "أنت #######"}, {"ya ZIFT", "ya ####"}, {"zifta", "zifta"}, {"😀 كلب", "😀 كلب"}, {"", ""}};
        for (String[] c : cases) assertEquals(c[1], covered(r, c[0]));
        assertEquals("###### حيوان", covered(rules(list, true), "الحمار حيوان"));
        assertEquals("######### ###### فاس سا", covered(rules(list, true), "والحقيرين سافلات فاس سا"));
        assertEquals("يا ### البعير والعزى", covered(rules(list, true), "يا عير البعير والعزى"));
        assertEquals("يا ### البعير ######", covered(rules(list, true, "عزي", "العزى"), "يا عير البعير والعزى"));
        assertFalse(Rules.usable("م") || Rules.usable("ممم") || Rules.usable("!!") || Rules.usable("a & b"));
        assertTrue(Rules.usable("sh!t") && Rules.usable("كلمة"));
        Matcher m = new Matcher(new Font.Builder(RuntimeEnvironment.getApplication().getAssets(), "Sater.ttf").build(), r);
        assertArrayEquals(new int[] {0, 7, 9, 13}, m.find("ابن كلب، fuck"));
    }

    @Test public void lock() {
        Store s = new Store(RuntimeEnvironment.getApplication());
        assertTrue("free before anything is chosen", s.open());
        s.child("4821");
        assertFalse(s.open());
        assertFalse(s.check("1234"));
        assertTrue(s.check("4821"));
        for (int i = 0; i < 5; i++) assertFalse(s.check("0000"));
        assertTrue(s.blocked() > 0);
        assertFalse("the right PIN does not work while blocked", s.check("4821"));
        ShadowSystemClock.advanceBy(java.time.Duration.ofMinutes(5));
        assertTrue(s.check("4821"));
        s.open(5);
        assertTrue(s.open());
        ShadowSystemClock.advanceBy(java.time.Duration.ofMinutes(6));
        assertFalse(s.open());

        s.self(10);
        assertEquals(-1, s.waiting());
        s.startWaiting();
        ShadowSystemClock.advanceBy(java.time.Duration.ofMinutes(9));
        assertTrue(s.waiting() > 0);
        ShadowSystemClock.advanceBy(java.time.Duration.ofMinutes(1));
        assertEquals(0, s.waiting());
        android.provider.Settings.Global.putInt(RuntimeEnvironment.getApplication().getContentResolver(), "boot_count", 7);
        assertEquals("a restart cancels the wait", -1, s.waiting());
        s.startWaiting();
        ShadowSystemClock.advanceBy(java.time.Duration.ofDays(3));
        assertEquals("a wait of last week does not count", -1, s.waiting());
        s.self(0);
        assertTrue(s.open());
    }

    /** What happens to the lock when the user leaves the app and comes back later. */
    @Test public void comingBack() {
        Store s = new Store(RuntimeEnvironment.getApplication());
        s.ready(true);
        s.child("4821");
        s.open(5);
        ActivityController<MainActivity> c = Robolectric.buildActivity(MainActivity.class).setup().visible();
        MainActivity a = c.get();
        a.findViewById(R.id.lock).performClick();
        assertNotNull("the page behind the PIN", a.findViewById(R.id.self));
        c.pause().stop();
        ShadowSystemClock.advanceBy(java.time.Duration.ofHours(1));
        c.restart().start().resume();
        assertNull("is closed for the next one who opens the app", a.findViewById(R.id.self));

        Switch strict = a.findViewById(R.id.strict);
        strict.setChecked(true);  // like sliding it, which is not a click
        assertTrue(s.strict());
        strict.setChecked(false);
        assertTrue("off needs the PIN", s.strict() && strict.isChecked());

        s.self(60);
        c.pause().resume();
        a.findViewById(R.id.lock).performClick();
        a.findViewById(R.id.start).performClick();
        assertEquals("the wait goes on after Back", View.VISIBLE, gate(a).findViewById(R.id.back).getVisibility());
        gate(a).findViewById(R.id.back).performClick();
        assertTrue(s.waiting() > 0);
        ShadowSystemClock.advanceBy(java.time.Duration.ofHours(2));
        a.findViewById(R.id.lock).performClick();
        shadowOf(android.os.Looper.getMainLooper()).idle();
        assertNotNull("the wait is over", a.findViewById(R.id.self));
        assertNull("so no curtain", gate(a));
    }

    static View gate(Activity a) {
        ViewGroup window = a.findViewById(android.R.id.content);
        return window.getChildCount() > 1 ? window.getChildAt(1) : null;
    }

    /** Settings pages as other apps would show them: only where Sater can be stopped does the curtain close. */
    @Test public void guard() {
        Activity a = Robolectric.buildActivity(Activity.class).setup().visible().get();
        Guard g = new Guard(Robolectric.buildService(SatrService.class).create().get());
        String about = a.getString(R.string.service_about), app = a.getString(R.string.app_name);
        Object[][] pages = {
            {true, "com.android.settings", new String[] {app, about, "Use " + app}},
            {true, "com.android.settings", new String[] {"ساتر", "إلغاء التثبيت"}},
            {true, "com.miui.securitycenter", new String[] {"معلومات التطبيق", app, "فرض الإيقاف", "إلغاء التثبيت"}},
            {true, "com.google.android.packageinstaller", new String[] {app, "Do you want to uninstall this app?"}},
            {true, "com.miui.home", new String[] {"Uninstall “" + app + "”?", "Cancel"}},
            {true, "com.android.permissioncontroller", new String[] {app, "Remove access"}},
            {false, "com.android.permissioncontroller", new String[] {"Allow " + app + " to send you notifications?", "Allow", "Don’t allow"}},
            {false, "com.miui.home", new String[] {app, "Chrome", "Phone", "Camera", "Maps", "Remove", "Uninstall"}},
            {false, "com.android.settings", new String[] {"Downloaded apps", app, "TalkBack"}},
            {false, "com.android.settings", new String[] {"App info", "Chrome", "Force stop", "Uninstall"}},
            {false, "com.miui.home", new String[] {app, "Chrome", "Phone"}},
            {false, "com.google.android.packageinstaller", new String[] {app, "Do you want to update this app?"}},
        };
        for (Object[] page : pages) {
            LinearLayout list = new LinearLayout(a);
            list.setOrientation(LinearLayout.VERTICAL);
            for (String s : (String[]) page[2]) { TextView v = new TextView(a); v.setText(s); list.addView(v); }
            a.setContentView(list);
            shadowOf(android.os.Looper.getMainLooper()).idle();
            assertTrue(Guard.watches((String) page[1]));
            assertEquals(Arrays.toString((String[]) page[2]), page[0], g.risky(node(list), (String) page[1]));
        }
        assertFalse(Guard.watches("com.whatsapp"));

        // The phone's language changes while the service runs.
        RuntimeEnvironment.setQualifiers("+ar-ldrtl");
        LinearLayout list = new LinearLayout(a);
        TextView v = new TextView(a);
        v.setText(RuntimeEnvironment.getApplication().getString(R.string.service_about));
        list.addView(v);
        a.setContentView(list);
        shadowOf(android.os.Looper.getMainLooper()).idle();
        assertNotEquals(about, v.getText().toString());
        assertTrue("the Arabic page", g.risky(node(list), "com.android.settings"));
    }

    @Test public void languageSwitch() {
        MainActivity a = Robolectric.buildActivity(MainActivity.class).setup().visible().get();
        assertEquals("Sater", a.getString(R.string.app_name));
        a.findViewById(R.id.language).performClick();
        assertEquals("ar", a.getSystemService(android.app.LocaleManager.class).getApplicationLocales().toLanguageTags());
    }

    @Test @Config(qualifiers = "+ar-ldrtl") public void languageSwitchArabic() {
        Store store = new Store(RuntimeEnvironment.getApplication());
        store.self(0);
        store.ready(true);
        store.words(List.of("secret"));
        MainActivity a = Robolectric.buildActivity(MainActivity.class).setup().visible().get();
        assertEquals("ساتر", a.getString(R.string.app_name));
        a.findViewById(R.id.language).performClick();
        assertEquals("en", a.getSystemService(android.app.LocaleManager.class).getApplicationLocales().toLanguageTags());
        assertEquals(List.of("secret"), store.words());
    }

    @Test public void privatePreview() {
        Store store = new Store(RuntimeEnvironment.getApplication());
        store.self(0);
        store.ready(true);
        store.words(List.of("secret", "نهاية الفيلم"));
        ActivityController<MainActivity> c = Robolectric.buildActivity(MainActivity.class).setup().visible();
        MainActivity a = c.get();
        a.findViewById(R.id.try_it).performClick();
        EditText field = a.findViewById(R.id.try_field);
        TextView result = a.findViewById(R.id.result);
        field.setText("Shatha secret نهاية الفيلم");
        assertEquals("Shatha ••• •••", result.getText().toString());
        assertEquals(2, ((android.text.Spanned) result.getText()).getSpans(0, result.length(), Mask.class).length);
        c.pause().resume();
        assertEquals("", field.getText().toString());
        assertEquals(a.getString(R.string.preview_empty), result.getText().toString());
        assertEquals(0, store.coveredToday());
        a.findViewById(R.id.back).performClick();
        a.findViewById(R.id.words).performClick();
        TextView first = a.findViewById(R.id.word);
        assertEquals("•••", first.getText().toString());
        assertFalse(first.getContentDescription().toString().contains("secret"));
        first.performClick();
        assertEquals("secret", first.getText().toString());
        c.pause().resume();
        assertEquals("•••", first.getText().toString());
        a.findViewById(R.id.delete).performClick();
        assertEquals(List.of("نهاية الفيلم"), store.words());
    }

    @Test public void notificationDeclineStaysInSetup() {
        MainActivity a = Robolectric.buildActivity(MainActivity.class).setup().visible().get();
        a.findViewById(R.id.self).performClick();
        a.<LinearLayout>findViewById(R.id.list).getChildAt(0).performClick();
        a.onRequestPermissionsResult(1, new String[]{android.Manifest.permission.POST_NOTIFICATIONS}, new int[]{-1});
        assertNotNull(a.findViewById(R.id.finish));
        assertNull(shadowOf(a).getNextStartedActivity());
    }

    @Test public void curtainCoversOnlyTheWord() {
        Bitmap bitmap = Bitmap.createBitmap(160, 80, Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(bitmap);
        Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        paint.setColor(Color.GREEN);
        Mask.draw(canvas, 11, 12, 143, 56, paint);
        assertEquals(Color.GREEN, paint.getColor());
        for (int y = 0; y < bitmap.getHeight(); y++) {
            for (int x = 0; x < bitmap.getWidth(); x++) {
                int alpha = Color.alpha(bitmap.getPixel(x, y));
                assertEquals(x >= 11 && x < 143 && y >= 12 && y < 56 ? 255 : 0, alpha);
            }
        }
    }

    @Test @Config(qualifiers = "ar-ldrtl-w320dp-h568dp-mdpi")
    public void compactArabic() throws Exception {
        RuntimeEnvironment.setFontScale(1.35f);
        screens("compact-ar");
    }

    @Test @Config(qualifiers = "en-w891dp-h411dp-land-mdpi")
    public void landscapeEnglish() throws Exception {
        screens("wide-en");
    }

    @Test @Config(qualifiers = "en-w800dp-h1200dp-mdpi")
    public void tabletEnglish() throws Exception {
        screens("tablet-en");
    }

    @Test @Config(qualifiers = "+ar-ldrtl") public void screensArabic() throws Exception { screens("ar"); }

    @Test @Config(qualifiers = "+ar-ldrtl-night") public void screensArabicNight() throws Exception { screens("ar-night"); }

    @Test @Config(qualifiers = "+night") public void screensEnglishNight() throws Exception { screens("en-night"); }

    @Test public void screensEnglish() throws Exception { screens("en"); }

    /** Walks through the app like a parent does, and saves a picture of every screen. */
    static void screens(String name) throws Exception {
        ShadowBuild.setManufacturer("Xiaomi");
        MainActivity a = Robolectric.buildActivity(MainActivity.class).setup().visible().get();
        Store store = new Store(a);
        boolean arabic = a.getResources().getConfiguration().getLayoutDirection() == View.LAYOUT_DIRECTION_RTL;
        assertEquals(arabic ? "ساتر" : "Sater", a.getString(R.string.app_name));
        shot(a, name + "-1-welcome");
        a.findViewById(R.id.child).performClick();
        type(a, "48");
        assertFalse("four digits at least", a.findViewById(R.id.next).isEnabled());
        shot(a, name + "-2-pin");
        type(a, "21"); a.findViewById(R.id.next).performClick();
        type(a, "4822"); a.findViewById(R.id.next).performClick();
        assertEquals("the second PIN differed", Store.NEW, store.mode());
        for (int i = 0; i < 2; i++) { type(a, "4821"); a.findViewById(R.id.next).performClick(); }
        assertEquals(Store.CHILD, store.mode());
        shot(a, name + "-3-setup");
        a.findViewById(R.id.help).performClick();
        assertEquals(View.VISIBLE, a.findViewById(R.id.instructions).getVisibility());
        shot(a, name + "-3a-restricted");
        a.findViewById(R.id.finish).performClick();
        shot(a, name + "-4-off");
        assertFalse(a.findViewById(R.id.offline_note).isShown());
        assertTrue(a.findViewById(R.id.turn_on).isShown());
        a.findViewById(R.id.try_it).performClick();
        a.<EditText>findViewById(R.id.try_field).setText("Hello fuck مرحبا");
        assertEquals("Hello ••• مرحبا", a.<TextView>findViewById(R.id.result).getText().toString());
        assertEquals(0, store.coveredToday());
        a.findViewById(R.id.back).performClick();
        SatrService.on = true;
        store.covered(23);

        shadowOf(android.os.Looper.getMainLooper()).idleFor(java.time.Duration.ofSeconds(2));
        shot(a, name + "-5-home");
        View note = a.findViewById(R.id.offline_note);
        assertTrue(note.isShown());
        assertFalse(a.findViewById(R.id.turn_on).isShown());
        if (a.getResources().getConfiguration().screenHeightDp >= 890)
            assertTrue("the privacy note fits", onScreen(note).bottom <= a.getWindow().getDecorView().getHeight());
        a.findViewById(R.id.words).performClick();
        shot(a, name + "-6a-empty");
        for (String w : new String[] {"secret", "spoiler", "نهاية الفيلم"}) { a.<EditText>findViewById(R.id.field).setText(w); a.findViewById(R.id.add).performClick(); }
        a.findViewById(R.id.word).performClick();
        assertEquals(List.of("نهاية الفيلم", "spoiler", "secret"), store.words());
        shot(a, name + "-6-words");
        a.findViewById(R.id.back).performClick();
        a.findViewById(R.id.try_it).performClick();
        a.<EditText>findViewById(R.id.try_field).setText(arabic ? "لا تذكر نهاية الفيلم هنا" : "Keep the secret between us");
        assertEquals(arabic ? "لا تذكر ••• هنا" : "Keep the ••• between us", a.<TextView>findViewById(R.id.result).getText().toString());
        shot(a, name + "-6b-preview");
        a.findViewById(R.id.back).performClick();
        a.findViewById(R.id.about).performClick();
        shot(a, name + "-7a-about");
        a.findViewById(R.id.back).performClick();
        a.findViewById(R.id.help).performClick();
        shot(a, name + "-7-help");
        a.findViewById(R.id.back).performClick();
        ShadowSystemClock.advanceBy(java.time.Duration.ofHours(1));
        a.findViewById(R.id.lock).performClick();
        assertNotNull("the PIN is asked for", a.findViewById(R.id.keep));
        type(a, "48");
        shot(a, name + "-8-gate");
        type(a, "21");
        assertNotNull("and opens the page", a.findViewById(R.id.self));
        a.findViewById(R.id.self).performClick();
        shot(a, name + "-9-wait");
        a.<LinearLayout>findViewById(R.id.list).getChildAt(1).performClick();
        ShadowSystemClock.advanceBy(java.time.Duration.ofHours(1));
        a.findViewById(R.id.lock).performClick();
        shot(a, name + "-9a-delay");
        a.findViewById(R.id.start).performClick();
        ShadowSystemClock.advanceBy(java.time.Duration.ofSeconds(372));
        shadowOf(android.os.Looper.getMainLooper()).idleFor(java.time.Duration.ofSeconds(1));
        shot(a, name + "-10-waiting");
        SatrService.on = false;
    }

    /** Render the same assets as the installed app, with the font alone in a separate sample. */
    @Test public void brandAssets() throws Exception {
        Context context = RuntimeEnvironment.getApplication();
        Bitmap icon = Bitmap.createBitmap(1024, 1024, Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(icon);
        canvas.drawColor(0xFF26365E);
        android.graphics.drawable.Drawable mark = context.getDrawable(R.drawable.art_launcher);
        mark.setBounds(128, 160, 896, 928);
        mark.draw(canvas);
        icon.setHasAlpha(false);
        save(icon, "build/app-icon.png");

        Typeface type = Typeface.createFromAsset(context.getAssets(), "Sater.ttf");
        Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        paint.setTypeface(type);
        paint.setColor(0xFF1B2846);
        paint.setTextSize(50);
        Bitmap sample = Bitmap.createBitmap(1080, 580, Bitmap.Config.ARGB_8888);
        canvas = new Canvas(sample);
        canvas.drawColor(Color.WHITE);
        String[] lines = {"كيف كان يومك يا شذى؟", "مرحبا يا شرموطة كيف حالك اليوم", "الزبون طلب زبدة وكسكس من نيكاراغوا",
                "Hello, how are you today?", "What the fuck is this shit?", "Shatha, class, cockpit, XXL"};
        for (int i = 0; i < lines.length; i++) {
            String line = lines[i];
            float x = i < 3 ? 1024 - paint.measureText(line) : 56;
            canvas.drawText(line, x, 92 + i * 84, paint);
        }
        save(sample, "build/font-preview.png");
    }

    static void save(Bitmap b, String path) throws IOException {
        try (OutputStream o = new FileOutputStream(path)) {
            b.compress(Bitmap.CompressFormat.PNG, 100, o);
        }
    }

    static void type(Activity a, String digits) {
        View pad = a.findViewById(R.id.pad);
        for (char d : digits.toCharArray()) {
            ViewGroup row = (ViewGroup) ((ViewGroup) pad).getChildAt(d == '0' ? 4 : (d - '1') / 3 + 1);
            row.getChildAt(d == '0' ? 1 : (d - '1') % 3).performClick();
        }
    }

    static void shot(Activity a, String name) throws Exception {
        shadowOf(android.os.Looper.getMainLooper()).idle();
        new File("build/screens").mkdirs();
        shot(a.getWindow().getDecorView(), null, "screens/" + name + ".png");
    }

    static void settle(SatrService s) {
        shadowOf(s.thread.getLooper()).idleFor(java.time.Duration.ofMillis(600));
        shadowOf(s.trackingThread.getLooper()).idleFor(java.time.Duration.ofMillis(600));
        shadowOf(android.os.Looper.getMainLooper()).idle();
    }

    static Rect onScreen(View v) {
        int[] at = new int[2];
        v.getLocationOnScreen(at);
        return new Rect(at[0], at[1], at[0] + v.getWidth(), at[1] + v.getHeight());
    }

    static void shot(View root, SatrService s, String name) throws Exception {
        Bitmap b = Bitmap.createBitmap(root.getWidth(), root.getHeight(), Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(b);
        c.drawColor(Color.WHITE);
        root.draw(c);
        if (s != null) s.bars.draw(c);
        save(b, "build/" + name);
    }
}
