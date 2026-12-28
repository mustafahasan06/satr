# Sater (ساتر)

[Download the Android APK](https://github.com/mustafahasan06/satr/releases/download/v0.3.4/Sater.apk) · [Design kit](https://github.com/mustafahasan06/satr/releases/download/v0.3.0/Sater-Design.zip) · [العربية](README.md)

Sater covers swear words with a small curtain in supported Android apps. Parents can set up a child’s phone, and anyone can use it on their own. The interface switches between Arabic and English. Both languages and Arabic written in Latin letters are filtered together.

<img src="docs/screens-en.png" alt="Screens of Sater: welcome, home, my words, and the lock with the parent PIN">

<img src="docs/bars.png" width="500" alt="Swear words covered in Arabic and English text">

**Prototype for Android 13 and newer.** Tested with Robolectric and on an Android 16 emulator. This build has not been tested on a physical phone.

## What it does

- Covers only the word and leaves the rest of the text readable. It knows the Arabic dialects from Morocco to the Gulf.
- **For your child's phone:** a parent PIN protects the settings, and also appears when someone tries to turn Sater off or remove it.
- **For your own phone:** a wait of your choice before it turns off (10 minutes, an hour or a day), so you can change your mind.
- **My words:** add any word or phrase you want covered.
- **Mild insults:** an extra option that covers words such as حمار (donkey) and كلب (dog), even when they are meant normally.
- Sends a notification when the phone has stopped it.
- **Filter preview** lets you test a sentence before turning on the service. The text is cleared when you leave and does not count towards your daily total.

## Privacy

Sater uses Android's Accessibility permission to read the text on the screen. That is a powerful permission, so:

- The app has [no internet permission](AndroidManifest.xml), so it cannot send your text anywhere. It only asks to send notifications and to run after a restart.
- It never saves your texts. It keeps only your settings, your own words and today's number of covered words, on the phone.
- All of the code is here to check.

## Install

Needs Android 13 or newer.

1. Download [Sater.apk](https://github.com/mustafahasan06/satr/releases/download/v0.3.4/Sater.apk) and open it on your phone.
2. Open Sater and follow the steps. It asks you to turn it on in the accessibility settings.
3. If Android says "Restricted setting", tap **Open app info** in Sater, allow restricted settings (in the ⋮ menu or at the bottom
   of the page), then go back and turn it on. This may be needed again after an update.
4. On Xiaomi, Redmi and POCO, also turn on Autostart and set Battery saver to "No restrictions".

## What it can't do

- It can't cover text inside pictures and videos, or anything spoken.
- Words can show briefly during fast swipes or when an app takes time to report their text or position.
- It covers a whole text box when an app does not say where its letters are.
- A strip can appear in an empty place when another page with a swear word lies behind the one you see.
- The PIN makes it hard to turn Sater off, not impossible: safe mode or a computer gets around it. It works best together with a good talk.
- Nobody can recover the PIN. If you forget it, start the phone in safe mode, remove Sater and install it again.
- No list has every swear word. If one is missing, or an ordinary word is covered, please [report it](https://github.com/mustafahasan06/satr/issues).
- It does not work on iPhone, where apps cannot read or cover other apps.

## Change the words

The words live in [satr-font](https://github.com/mustafahasan06/satr-font/blob/main/README.en.md). Sater looks each word up in that font, so both share one list.
Phrases and mild insults are in the file `phrases.txt` of the same project.

## Build

Needs Python 3.11 and a JDK, both or newer (JDK 21 for the tests). For now it builds on Windows only.
It does not need the Android SDK. The first build downloads about 220 MB of open-source tools to `tools`.

```sh
python build_apk.py
mvn test
```

The tests save a picture of every screen in `build/screens`.

Sater tracks known words independently of scans for new ones. A black strip follows the word while scrolling. It shares up to one extra line of coverage between the previous and current positions, or up to three during a sustained fast fling. The curtain returns when scrolling stops.

For one or two tracked rows in motion, Sater targets an 8 ms polling interval and backs off at rest. The other app's response time still affects how soon the word is covered. Sater moves up to four prepainted masks using `SurfaceControl`. It draws additional masks on the overlay canvas and uses that same fallback when child surfaces are unavailable.

To catch a quick reversal, Sater keeps up to two recently hidden, non-editable rows in memory for up to 2.5 seconds. It checks their visibility and text again before drawing. Changing pages or switching off the screen clears them.

`TrackingTest` replays vertical offsets from a screen recording with discovery paused. To time drawing alone, run `mvn test "-Dsater.benchmark=true"`. This benchmark excludes the time other apps take to reply on a phone.

The first build also makes your own signing key in the folder `.satr` in your home folder. Android refuses an update signed with
another key, so your own build cannot replace the released app without uninstalling it first.

To use a local build of the colour font, run `python build_apk.py --font ../satr-font/dist/Sater.ttf`. The default build downloads and verifies the font, phrases and test cases from [Sater font 0.3.0](https://github.com/mustafahasan06/satr-font/releases/tag/v0.3.0).

[Design and assets](design/README.md) · [iOS development guide](docs/ios.md)

## Credits

The app is under the [MIT licence](LICENSE). The fonts inside it have their own licences:
see [credits](licenses/credits.txt).
