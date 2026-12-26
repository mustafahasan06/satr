# ساتر · Sater

<div dir="rtl">

## فكرة الهوية

ستارة فوق الكلمة التي اختار القارئ إخفاءها. ثلاث طيّات وحاشية واحدة تميّز الشعار حتى بحجم صغير. تستهدف الواجهة الأهل وكل شخص يريد أن يقرأ من دون شتائم، بلغة مباشرة ومحايدة.

[الواجهات العربية](../docs/screens-ar.png) · [الواجهات الإنجليزية](../docs/screens-en.png) · [مثال على إخفاء الكلمات](../docs/bars.png) · [دليل مطوّر آيفون](../docs/ios.md)

## استخدام الستارة

- تظهر الستارة منسدلة عندما يعمل الفلتر، ومعها حالة الفلتر وعدد الكلمات المخفية اليوم. ترتفع الستارة عند توقّفه ليظهر زر التشغيل.
- يمكن إكمال الإعداد لاحقًا وتجربة «معاينة الفلتر» من الرئيسية قبل منح صلاحية قراءة الشاشة. يُمسح النص عند مغادرة المعاينة ولا يدخل في العدّاد.
- تبدأ الكلمات المحفوظة مخفية. تكشف اللمسة كلمة واحدة وتخفيها اللمسة التالية. تعود الكلمات مخفية عند مغادرة التطبيق.
- زر اللغة متاح في البداية والرئيسية. تظل الفلترة بالعربية والإنجليزية معًا.

## حدود التجربة

لقطات الشاشات مولّدة باختبارات Robolectric مع رسم أندرويد 16. الأرقام والأمثلة بيانات اختبار. شملت المراجعة اتجاهَي القراءة، والوضعين الفاتح والداكن، وخطًا أكبر على شاشة صغيرة، ووضع الشاشة الأفقي وجهازًا لوحيًا. ما زالت تجربة الصلاحيات فوق تطبيقات أخرى، ولوحة المفاتيح، وقراءة الشاشة على هاتف فعلي مطلوبة قبل اعتماد نسخة مستقرة.

</div>

## Visual specification

| Use | Value |
|---|---|
| Background for the light mark and button | Navy `#26365E` |
| Hem on the mark | Red `#CB4F60` |
| Rail on the mark | Gold `#ECC17A` |
| Page and text in daylight | `#F7F7F4` and `#1B2846` |
| Page and text at night | `#101626` and `#F4F6FC` |
| Layout | 16–22 dp outer spacing, 560 dp maximum reading width, 24 dp control icons |
| Type | IBM Plex Sans Arabic, regular and semibold. Body 16 sp, notes 14 sp, page headings 26–30 sp. Scale with system text settings. |

Use [the navy mark](art/brand.svg) on light surfaces and [the ivory mark](art/launcher.svg) on navy. Keep the folds in their original order. Draw the translated name as live text. Red and gold on the fabric are decorative. A written label always states whether filtering is on.

Use [welcome](art/welcome.svg) behind the first question’s header, [active](art/active.svg) behind the daily count and [paused](art/paused.svg) above the action to enable filtering. The shallow [valance](art/valance.svg) is an optional trim. Keep secondary pages plain. Use the [word cover](art/word_mask.svg) for a single word. It must be opaque all the way to the bounds. Fall back to a solid fill when gradient rendering is unavailable.

Use the [control icons](icons/filters.svg) as monochrome templates. Mirror the back and forward arrows in Arabic. Keep PIN digits and countdowns in their original order. The interface follows the [Android app language setting](https://developer.android.com/guide/topics/resources/app-languages). The filtering font and the interface font have separate roles. Use Sater.ttf only where word matching or covering is intended.

## Handoff for iOS

Extract [Sater-Design.zip](https://github.com/mustafahasan06/satr/releases/download/v0.3.0/Sater-Design.zip) and open the [iOS development guide](../docs/ios.md). The kit contains the following files.

- `design/art` and `design/icons` contain 32 editable SVGs. The originals use paths and gradients without linked images or embedded text fonts.
- `design/colors.json` lists the light and dark colours. Eight-digit values have alpha first.
- `iOS/Sater.xcassets` contains tintable icons, full-colour artwork, adaptive colours and the opaque 1024 px icon. Add the catalog to your target and select `SaterAppIcon` in the [app icon settings](https://developer.apple.com/documentation/xcode/configuring-your-app-icon). For example, use `Image("sater_family")` and `Color("sater_accent")` in SwiftUI.
- `iOS/Sater.xcstrings` contains shared Arabic and English labels. Use table `Sater` and keys such as `whose`. The complete Android strings are under `res` for reference. Write platform-specific copy for Safari permissions, coverage and privacy. Validate Arabic plurals and RTL navigation before shipping.
- `docs/screens` contains 60 reference screens across both languages and appearances. `docs/font-preview.png` shows the font alone. `docs/bars.png` shows the Android service rendering on sample text.
- `font/Sater.ttf` is the same file embedded in the prototype. Keep the notices in `font/` with it. The matching code and phrase list live in the two project repositories.

The archive has been checked for valid XML, JSON and image references. It has not been built with Xcode. Verify SVG gradients, catalogue names, Arabic shaping and icon masks on an Apple device. The iOS assets are design resources. The Android accessibility service cannot be copied directly into an iOS target.

## Rebuilding the kit from the Android repository

Build the font in a sibling `satr-font` checkout first. Run these commands in the Android project with JDK 21 and Maven available.

```sh
python design/sync.py
python build_apk.py --font ../satr-font/dist/Sater.ttf
mvn test
java design/Boards.java ../satr-font
python design/export.py
```

The optional folder argument to `Boards.java` also updates the font project’s documentation images. Repackage the Xiaomi theme after changing those images. The exporter copies the signed APK’s font into the kit. It does not include any signing material.
