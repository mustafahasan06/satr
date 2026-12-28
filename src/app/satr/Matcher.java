package app.satr;

import android.content.Context;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.graphics.fonts.Font;
import android.graphics.fonts.FontFamily;
import android.graphics.text.PositionedGlyphs;
import android.graphics.text.TextRunShaper;
import android.util.LruCache;
import java.io.IOException;
import java.io.InputStream;
import java.util.Arrays;
import java.util.Map;
import java.util.TreeMap;
import java.util.regex.Pattern;

/**
 * Finds swear words by shaping text with Sater.ttf and looking for its bar glyphs, so the font and
 * the app share one set of rules: the word lists and build.py of the font. Rules adds what needs more than one word.
 */
final class Matcher {
    /** Three or more single characters with spaces between them ("f u c k"), or one plain word. */
    private static final Pattern WORDS = Pattern.compile(
            "(?<![^\\s\u00a0])[^\\s\u00a0](?:[ \u00a0][^\\s\u00a0]){2,}(?![^\\s\u00a0])|[^\\s\u00a0]+");
    private static final Pattern INVISIBLE = Pattern.compile("[\\p{Cf}\\s\u00a0]+");
    private static final int BARS = 6;  // cs.start, cs.mid, cs.end, ar.start, ar.mid, ar.end
    private static final int[] EMPTY = {};

    private final Paint paint = new Paint();
    private final LruCache<String, Boolean> known = new LruCache<>(8000);
    private final Font satr;
    private final int firstBar;
    volatile Rules rules;

    static Matcher load(Context context, Store store) {
        try {
            return new Matcher(new Font.Builder(context.getAssets(), "Sater.ttf").build(), rules(context, store));
        } catch (IOException e) { throw new IllegalStateException(e); }
    }

    static Rules rules(Context context, Store store) {
        try (InputStream list = context.getAssets().open("phrases.txt")) {
            return new Rules(list, store.strict(), store.words());
        } catch (IOException e) { throw new IllegalStateException(e); }
    }

    void clearCache() { known.evictAll(); rules.clearCache(); }

    Matcher(Font font, Rules rules) {
        satr = font;
        this.rules = rules;
        paint.setTypeface(new Typeface.CustomFallbackBuilder(new FontFamily.Builder(font).build()).build());
        PositionedGlyphs probe = shape("fuck", false);
        firstBar = probe.getGlyphId(0);  // build.py adds the six bar glyphs in a row, cs.start first
        if (probe.getGlyphId(3) != firstBar + 2 || hidden("hello")) throw new IllegalStateException("not the Sater font");
    }

    /** Start and end of every word to cover, one after the other. */
    int[] find(CharSequence text) {
        if (text.length() == 0) return EMPTY;
        TreeMap<Integer, Integer> found = new TreeMap<>();
        rules.find(text, (from, to) -> found.merge(from, to, Math::max));
        for (java.util.regex.Matcher m = WORDS.matcher(text); m.find(); ) {
            if (covered(m.group())) found.merge(m.start(), m.end(), Math::max);
        }
        if (found.isEmpty()) return EMPTY;
        int[] all = new int[found.size() * 2];
        int n = 0;
        for (Map.Entry<Integer, Integer> f : found.entrySet()) {  // join the ones that overlap
            if (n == 0 || f.getKey() >= all[n - 1]) {
                all[n++] = f.getKey();
                all[n++] = f.getValue();
            } else all[n - 1] = Math.max(all[n - 1], f.getValue());
        }
        return n == all.length ? all : Arrays.copyOf(all, n);
    }

    private boolean covered(String token) {
        // Most words repeat while scrolling. Only run the invisible-character regex on a cache miss.
        Boolean bad = known.get(token);
        if (bad != null) return bad;
        String word = INVISIBLE.matcher(token).replaceAll("");
        if (!word.equals(token) && (bad = known.get(word)) != null) return bad;
        boolean result = hidden(word);
        if (word.length() <= Rules.MAX_CACHED_WORD) known.put(word, result);
        return result;
    }

    private boolean hidden(String word) {
        boolean ltr = false, rtl = false;
        for (int i = 0; i < word.length(); i++) {
            byte d = Character.getDirectionality(word.charAt(i));
            ltr |= d == Character.DIRECTIONALITY_LEFT_TO_RIGHT;
            rtl |= d == Character.DIRECTIONALITY_RIGHT_TO_LEFT_ARABIC;
        }
        return ltr && hasBar(shape(word, false)) || rtl && hasBar(shape(word, true));
    }

    private PositionedGlyphs shape(String word, boolean rtl) {
        return TextRunShaper.shapeTextRun(word, 0, word.length(), 0, word.length(), 0, 0, rtl, paint);
    }

    private boolean hasBar(PositionedGlyphs glyphs) {
        for (int i = 0; i < glyphs.glyphCount(); i++) {
            int bar = glyphs.getGlyphId(i) - firstBar;
            if (bar >= 0 && bar < BARS && glyphs.getFont(i).equals(satr)) return true;  // emoji use another font
        }
        return false;
    }
}
