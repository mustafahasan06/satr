# Building Sater for iPhone

A guide for a developer who has both repositories, [satr](https://github.com/mustafahasan06/satr) (the Android app) and
[satr-font](https://github.com/mustafahasan06/satr-font) (the font and the word lists), and wants to make an iOS version.

There is no iOS code yet, and nothing here has run on an iPhone. Facts about iOS come from Apple's documentation, read on
26 December 2026 and linked. What was tested, and how, is said where it matters. What is only an idea is marked as one.

## 1. The short answer

**The Android app cannot be ported as it is.** It reads the text of every app through an accessibility service and draws strips
over it. iOS gives apps no way to read or cover other apps, and no way to replace the system font.

**What can be built is Sater for the web on iPhone:** a Safari extension that covers the words on every web page, inside an app
with the same settings and design. It reaches Google, YouTube comments, forums, and the web versions of Instagram, X and Facebook.
It does not reach the apps themselves, such as WhatsApp, TikTok and Instagram. Say this clearly to parents in the app and in the store.

| Way | What it reaches | Verdict |
|---|---|---|
| [Safari web extension](https://developer.apple.com/documentation/safariservices/safari-web-extensions) | Every page in Safari | **Build this first** |
| [Family Controls](https://developer.apple.com/documentation/familycontrols) | Keeps a child from deleting the app | Add it second, for the child mode |
| Own browser with `WKWebView` and the same script | Every page opened in it, with no permission for each site | Good later addition, if Safari itself is limited in Screen Time |
| [Custom keyboard](https://developer.apple.com/documentation/uikit/creating-a-custom-keyboard) | What the child types, not what they read | Optional. It is another product, and the child can switch keyboards |
| [Message filter](https://developer.apple.com/documentation/identitylookup/sms-and-mms-message-filtering) | SMS and MMS from unknown senders only, never iMessage or contacts | Can only sort a message as unwanted, not cover a word |
| [Fonts installed by an app](https://developer.apple.com/documentation/coretext/ctfontmanagerregisterfonturls(_:_:_:_:)) or a [profile](https://developer.apple.com/documentation/devicemanagement/font) | Only apps that let the user choose a font | Does not change the system font. Not useful |
| [Network content filter](https://developer.apple.com/documentation/networkextension/content-filter-providers) | Blocks whole connections | Cannot change words inside a page |
| [Screen broadcast](https://developer.apple.com/documentation/replaykit/rpbroadcastsamplehandler) | Sees the screen | Cannot draw over it. Do not use it |

## 2. What you can reuse

| File | What it is | On iOS |
|---|---|---|
| `Sater.ttf` ([release](https://github.com/mustafahasan06/satr-font/releases)) | A font that holds all single-word rules | Use as it is |
| `phrases.txt` (same release) | Phrases, mild insults, words never to cover | Use as it is |
| `test.py` (same release) | Words that must and must not be covered | Use as test data |
| `src/app/satr/Matcher.java` | Finds words with the font | Ported to JavaScript in section 4 |
| `src/app/satr/Rules.java` | Finds phrases, mild insults and the user's own words | Port it, see section 5 |
| `src/app/satr/Store.java` | Settings, PIN, waiting time | Port the behaviour, see section 7 |
| `design/art/`, `design/icons/` and `src/app/satr/Mask.java` | Curtain vectors, controls and the word cover | Use the SVGs or the asset catalog in the design kit |
| `res/values`, `res/values-ar`, `res/values-night` | Texts in English and Arabic, day and night colours | Copy, see section 8 |
| `test/app/satr/SatrTest.java` | Tests | `words`, `phrases`, `lock` and `comingBack` describe behaviour that iOS needs too |
| `SatrService.java`, `Guard.java`, `Watch.java`, `Setup.java`, `Pad.java`, `Gate.java` | Android screens and services | Read for the behaviour, then write new ones |

Use `Sater.ttf` from the [matching font release](https://github.com/mustafahasan06/satr-font/releases/tag/v0.3.0). Keep the font and test data on the same version.

Do not copy the word lists into the iOS project by hand. Download the three release files in the build and check their SHA-256,
as `build_apk.py` does, so both apps stay in step with the font.

## 3. How a word is found

The word lists are compiled into the font. When a listed word is shaped, OpenType rules replace its letters with bar glyphs.
So the app does not search the lists. It shapes each word with `Sater.ttf` and looks whether a bar glyph comes out.

- The six bar glyphs are `cs.start`, `cs.mid`, `cs.end` for Latin and `ar.start`, `ar.mid`, `ar.end` for Arabic. The font keeps glyph names.
- The rules are in the `ccmp` feature, which is always on.
- Shape **one word at a time**. Android does, and `test.py` checks exactly that.
- Three or more single characters with spaces between them count as one word, so spelled-out words are found too.
- Remove invisible characters (Unicode `Cf`) before shaping.
- Give the direction yourself: right to left for Arabic letters, left to right for others. A word with both is shaped twice.
- Remember the answer for each word. Android keeps the last 8,000.

This already handles prefixes and endings, harakat, kashida, repeated letters, letters split by symbols, and digits used as letters.
Do not write a second matcher with regular expressions: the two would disagree from the first day.

### Use HarfBuzz, not Core Text

Android, Chrome and `test.py` shape text with [HarfBuzz](https://github.com/harfbuzz/harfbuzz). Safari and iOS use Core Text,
and nobody has tried this font there. If you match with HarfBuzz, you get the result the tests already prove:

- In JavaScript: [harfbuzzjs](https://github.com/harfbuzz/harfbuzzjs) (MIT). `harfbuzz.wasm` is about 440 KB, and `Sater.ttf` about 1 MB.
- In Swift: compile HarfBuzz's single file `src/harfbuzz.cc` into the app.

Core Text matters only if you want the font itself to draw the bars, for example in text boxes. Find out first, it takes five minutes:

1. Download `try.html` from the font's release and run `python -m http.server` in its folder.
2. Open `http://<address of the computer>:8000/try.html` in Safari on an iPhone in the same Wi-Fi.
3. Check that Shatha and شذى are readable. Type a test item from `HIDE` in `test.py` and confirm that the filter covers only that word. Repeat with items from `SHOW`.

## 4. The core of the extension

This JavaScript example follows the single-word matching logic in `Matcher.java`. Test it with the `HIDE` and `SHOW` lists in `test.py` and with the three word lists before running it on live pages.

```js
// matcher.mjs
import * as hb from "harfbuzzjs";

// Three or more single characters with spaces between them, or one plain word.
const WORDS = /(?<![^\s\u00a0])[^\s\u00a0](?:[ \u00a0][^\s\u00a0]){2,}(?![^\s\u00a0])|[^\s\u00a0]+/g;
const INVISIBLE = /[\p{Cf}\s\u00a0]+/gu, ARABIC = /\p{Script=Arabic}/u, OTHER = /(?!\p{Script=Arabic})\p{L}/u;
const BARS = ["cs.start", "cs.mid", "cs.end", "ar.start", "ar.mid", "ar.end"];

/** ttf: Sater.ttf as an ArrayBuffer. Returns find(text), which gives [start, end] of every word to cover. */
export function matcher(ttf) {
  const font = new hb.Font(new hb.Face(new hb.Blob(ttf)));
  const bars = new Set(BARS.map(name => font.glyphFromName(name))), known = new Map();
  const covered = (word, direction) => {
    const buffer = new hb.Buffer();
    buffer.addText(word);
    buffer.guessSegmentProperties();
    buffer.setDirection(direction);
    hb.shape(font, buffer);
    return buffer.getGlyphInfos().some(glyph => bars.has(glyph.codepoint));
  };
  const hidden = word => OTHER.test(word) && covered(word, hb.Direction.LTR) || ARABIC.test(word) && covered(word, hb.Direction.RTL);
  return text => [...text.matchAll(WORDS)].filter(([match]) => {
    const word = match.replace(INVISIBLE, "");
    if (!known.has(word)) known.set(word, hidden(word));
    return known.get(word);
  }).map(m => [m.index, m.index + m[0].length]);
}
```

Cover the words with the [CSS Custom Highlight API](https://developer.mozilla.org/en-US/docs/Web/API/CSS_Custom_Highlight_API)
(Safari 17.2 or newer). It paints over parts of a text without changing the page, so sites do not break. This was tested in Chrome only:
it covered every listed word in Arabic, Latin letters, links and dark boxes, and the page's HTML stayed the same.

```js
// cover.mjs
const SKIP = "script,style,noscript,textarea,input,[contenteditable]", ranges = new Highlight();
CSS.highlights.set("satr", ranges);

export function cover(root, find) {
  const nodes = document.createTreeWalker(root, NodeFilter.SHOW_TEXT);
  for (let n; (n = nodes.nextNode()); ) {
    if (n.parentElement?.closest(SKIP)) continue;
    for (const [from, to] of find(n.data)) {
      const r = new Range();
      r.setStart(n, from);
      r.setEnd(n, to);
      ranges.add(r);
    }
  }
}
```

```css
::highlight(satr) { color: #26365E; background-color: #26365E; text-shadow: none; text-decoration: none; }
```

A highlight can only be a flat colour. The striped cloth of the Android app would need boxes placed with `Range.getClientRects()` and moved
on every scroll and layout change. Start with the flat colour.

### What still has to be added

- **Pages that change.** Watch with a `MutationObserver` (`childList`, `characterData`, `subtree`). When a text changes or goes away, delete its old ranges first.
  Busy pages change nonstop, so rest between two scans at least as long as the last one took. Android does the same (`nextScan` in `SatrService.java`).
- **Words split over several elements**, such as half of a word in bold. Join the text of neighbouring inline elements before matching. Phrases need this too.
- **Shadow DOM.** A `TreeWalker` does not enter it. Walk every open shadow root, and add the CSS rule inside it.
- **Frames.** Set `"all_frames": true`.
- **Text boxes.** Highlights do not work in `input` and `textarea`. If the Core Text test in section 3 passes, give them `Sater.ttf` as their font. Never touch password boxes.
- **`user-select: none`.** Safari [ignores the highlight there](https://webkit.org/b/278455). Android does not have this problem, so test it on real sites.

### Where to run HarfBuzz (decide this first)

It is not known whether Safari lets a content script compile WebAssembly on sites with a strict content security policy. Try in this order:

1. In the content script. Fastest, but every tab loads the font again.
2. In the background script, with `script-src 'self' 'wasm-unsafe-eval'` for `extension_pages`. The content script sends the new words in batches
   and keeps the answers. On iOS the background script must not be persistent, so Safari may unload it and it has to start again quickly.
3. In the native part of the extension, in C++. The background script asks it with `sendNativeMessage`.

## 5. Phrases, mild insults and own words

`Rules.java` does what a font cannot, because a font sees one word at a time. The format is explained at the top of `phrases.txt`:

| Line | Meaning |
|---|---|
| `ابن/بنت كلب/كلبة` | A phrase. `/` separates the choices for one place |
| `ابو~` | Also with a pronoun ending |
| `? حمار~` | Only if "Cover mild insults too" is on |
| `? سافل/حقير*` | A star at the end of the line: every word on the line, with any ending |
| `! بعير` | Never cover this word |

Port the class line by line and use the table in the `phrases` test as your test. These are the traps:

- **Positions** are UTF-16 units. JavaScript strings match Java. In Swift use `NSString` and `NSRange`, not `String.Index`.
- **`plain()`** does NFKD first, then lower case, then drops everything that is not a letter or digit. In Swift: `decomposedStringWithCompatibilityMapping`.
- **Regular expressions:** `\h` does not exist in JavaScript. `[\u0600-\u06ff&&[^ل]]` becomes `[[\u0600-\u06ff]--[ل]]` with the `v` flag.
- **Prefixes:** the first word of a phrase may have any prefix. From later words, do not strip و and ف ("and"): "the son and the dog" is not an insult.
- **`GAP`** has no comma and no new line in it, for the same reason.
- **Own words** are matched like phrases, with endings. `usable()` refuses words that would cover almost everything.
- **Joining:** phrases and single words can overlap. `find()` in `Matcher.java` merges them.

## 6. Parts of the iOS app

```
Sater (app, SwiftUI)            welcome, PIN or wait, home, my words, help
  App Group                    strict mode, own words, on or off
Sater Extension (native part)   SafariWebExtensionHandler reads the App Group
  manifest.json                version 3, content script on all sites
  background script            asks the native part for the settings, gives them to the pages
  content script               finds and covers
  Sater.ttf, phrases.txt        from the font's release
```

- [Content scripts cannot talk to the native part](https://developer.apple.com/documentation/safariservices/messaging-between-the-app-and-javascript-in-a-safari-web-extension).
  Only the background script can, with the `nativeMessaging` permission.
- An iOS app cannot send a message to its extension. Read the settings again when a page loads or becomes visible.
- Minimum version: iOS 17.2, because of the highlights. With iOS 26.2 the app can also ask
  [whether the extension is on](https://developer.apple.com/documentation/safariservices/sfsafariextensionmanager).

Setup steps the app must explain, instead of Android's accessibility page:

1. Turn on Sater in Settings, in the extensions of Safari.
2. Set "All Websites" to Allow there. Without this, Safari [asks again on each site](https://developer.apple.com/documentation/safariservices/managing-safari-web-extension-permissions) and nothing is covered until then.
3. Allow it in private browsing too.

## 7. The lock

On Android, Sater closes a curtain over the settings page where it could be turned off. iOS does not allow that. The nearest things are:

- **Inside the app** the lock works as on Android: the PIN or the wait protects strict mode, own words and the mode itself. Keep these numbers from `Store.java`:
  a PIN of 4 to 6 digits, stored only as a salted PBKDF2 hash. After every 5 wrong tries it is blocked, first for 30 seconds, then twice as long each time, up to 64 minutes.
  A right PIN opens the settings for 5 minutes. The waits are none, 10 minutes, 1 hour and 1 day. A restart cancels a wait, and a finished one expires after a day.
  Use a clock that does not follow the date in the settings, such as `mach_continuous_time`. Keep the hash in the Keychain.
- **Child mode:** ask for [Family Controls](https://developer.apple.com/documentation/familycontrols) with `.child`. A parent in the same Family Sharing group must approve.
  Then the child cannot delete the app or sign out of iCloud. With `.individual` these limits do not apply.
- **The switch in Safari stays open to the child.** Family Controls does not lock it. An idea nobody has tried: when `SFSafariExtensionManager` says the extension is off,
  block Safari with `ManagedSettings` until it is on again.
- **Schools** that supervise their iPhones can lock it: the [Safari extension settings](https://developer.apple.com/documentation/devicemanagement/safariextensionsettings) know the state `AlwaysOn` since iOS 18.
- **Other browsers** do not run Safari extensions. A parent has to block them in Screen Time. Test pages that open inside other apps as well. Apple does not document whether extensions run there.

Family Controls needs [Apple's approval](https://developer.apple.com/documentation/familycontrols/requesting-the-family-controls-entitlement) before you can publish. Ask early, for the app and for each Screen Time extension.

## 8. Design and texts

- The product is **Sater** in English and **ساتر** in Arabic. Use direct language for parents and for people filtering their own phones.
- A deep navy curtain with a red hem and two fine gold lines frames the name. A lowered curtain indicates active filtering. A raised curtain means the filter is off. Always pair that change with a text label.
- Start with the [design notes](../design/README.md), the [Arabic screens](screens-ar.png) and the [English screens](screens-en.png). The handoff archive contains the original paths, the two colour schemes, a 1024 px icon and an Xcode asset catalog.
- Start with the shared labels in `iOS/Sater.xcstrings` from the design archive. The remaining Arabic and English strings are under `res/values-ar` and `res/values`. Replace Android permission steps with the relevant Safari controls. Keep both filtering languages active regardless of the UI language. Mirror reading order and navigation arrows, keep PIN keys and the brand mark in their original order.
- The Android controls use a subset of IBM Plex Sans Arabic. Use the complete licensed face or a system font with good Arabic support for new copy.
- A local preview must work before any website access. Clear the sample on backgrounding and exclude it from counters. Use a solid opaque cover if the browser cannot display the pleats.

## 9. Promises to keep

Parents trust Sater because of these. They should be true on iPhone too:

- No internet use at all, no accounts, no analytics, no advertising. iOS has no "no internet" permission to point to, so the open code and the App Store privacy label ("Data Not Collected") have to show it.
- Never save or send a text from a page. Only settings, own words and today's number of covered words are kept, on the phone only.
- Never touch password boxes.
- Say what it cannot do: other apps, pictures, videos, speech, and a word that shows for a moment before it is covered.

## 10. What you need

- A Mac with Xcode, and an iPhone with iOS 17.2 or newer. The [Apple Developer Program](https://developer.apple.com/programs/) (99 USD a year) is needed to test the extension on an iPhone and to publish it. The simulator works without it.
- Without a Mac you can still start: Apple packs a plain web extension [in App Store Connect](https://developer.apple.com/documentation/safariservices/packaging-and-distributing-safari-web-extensions-with-app-store-connect) and sends it to TestFlight.
  Apple then makes the app around it, so there is no PIN and no own design, but it proves the covering on real phones.
- To build the font yourself: in `satr-font` run `pip install -r requirements.txt`, `python build.py`, `python test.py`.

App Store rules to read first ([guidelines](https://developer.apple.com/app-store/review/guidelines/)):

- **4.4.2:** a Safari extension should not ask for more websites than it needs. Explain in the review notes why Sater needs all of them.
- **2.3.6:** answer the age rating honestly. The app contains lists of swear words as data. Show none of them in the app or in the store pictures without a strip.
- **Kids Category:** has extra rules for links and data. Sater is made for parents and people who choose filtering for themselves, so it does not have to be in it.

## 11. Order of work

1. Open `try.html` on an iPhone (section 3). Write down whether Core Text draws the bars.
2. Make the smallest extension: section 4 with fixed settings. Find out where HarfBuzz can run. **If it cannot run anywhere, stop and think again before building anything else.**
3. Run the lists of `test.py` against it, then try real pages: Arabic news, YouTube comments, X, Instagram and Facebook on the web, a page with dark mode, a long comment thread.
4. Port `Rules.java` with the table of its test.
5. Add changing pages, frames, shadow DOM and split words. Measure speed and battery on an old iPhone.
6. Build the app: settings, own words, PIN and wait, then the curtain design.
7. Add Family Controls and the check whether the extension is on.
8. TestFlight with a few families, then the App Store.

It is ready for families when all of these are true:

- Every word in `HIDE` is covered and every word in `SHOW` stays readable, in Safari on a real iPhone.
- The `phrases` table passes, with mild insults on and off.
- Ordinary names such as Shatha and شذى stay visible in mixed Arabic and English text. Verify that only matched words disappear in posts, search results and profile lists.
- Scrolling a long comment page stays smooth.

## 12. Licences

- Android app: MIT ([LICENSE](../LICENSE)). You may port the code. Keep the copyright notice.
- `Sater.ttf`: SIL Open Font License 1.1. It may be shipped inside an app, with `OFL.txt`.
- Method and English rules: Childsafe, MIT. Word lists: partly LDNOOBW and MAGHREB-HOF, CC BY 4.0, which must be named in the app. The full list is in [credits.txt](../licenses/credits.txt). Show it in the iOS app too.
- HarfBuzz and harfbuzzjs: MIT-style licences. Add them to the credits.

Words that are missing or covered by mistake belong in [satr-font](https://github.com/mustafahasan06/satr-font/issues), so that both apps get the fix.
