package app.satr;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.BiConsumer;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * What the font cannot do, because it sees one word at a time: phrases such as "son of ...", ordinary words that
 * count as insults only in strict mode, and the user's own words. The format is explained in phrases.txt.
 */
final class Rules {
    static final int MAX_CACHED_WORD = 64;
    /** The same as AR_ALIKE, AR_PREFIXES and AR_SUFFIXES in the font's build.py, plus "يا". */
    private static final String FROM = "ٱىیېةہھۃکڪگڤپٮں", TO = "اييي" + "هههه" + "ككك" + "فببن";
    private static final String[] PREFIXES = ("و ف ب ك ل ال وال فال بال كال هال عال وبال لل ولل فلل وب فب ول فل وك فك يا يال").split(" ");
    private static final String[] ENDINGS = "هما ها هم هن ه كم كن كو ك نا ني ي هكي".split(" ");
    private static final Pattern TOKEN = Pattern.compile("[\\p{L}\\p{M}\\p{N}\\p{Cf}\u0640]+");
    /** Between the words of a phrase: spaces, or one sign as in ابن_الكلب. Not a comma or a new line: "a son, a dog" is a list. */
    private static final Pattern GAP = Pattern.compile("[\\h]{1,3}|[_\\-.'’!*@$+/]");

    /** Three equal letters are always stretched. Two are too in Arabic, but not in Latin: "good" is not "god". للكلب is a prefix and ل. */
    private static final Pattern STRETCHED = Pattern.compile("(\\p{L})\\1\\1"), DOUBLED = Pattern.compile("([\u0600-\u06ff&&[^ل]])\\1{1,2}");

    /**
     * Phrases by their first word. For each place in a phrase: the words that fit there, and whether they may have a
     * pronoun ending.
     */
    private record Phrase(List<Map<String, Boolean>> parts) {}
    private final Map<String, List<Phrase>> byFirst = new HashMap<>();
    private final Set<String> starts = new HashSet<>();  // words that count with every ending
    private int longestStart;
    private final Set<String> innocent = new HashSet<>();  // words that only look like a listed word with a prefix

    /** Only short tokens and their possible rules are reusable. Offsets, separators and neighbours change per row. */
    private record Head(String word, boolean single, List<Phrase> phrases) {}
    private final Map<String, Head> heads = Collections.synchronizedMap(new LinkedHashMap<>(128, .75f, true) {
        @Override protected boolean removeEldestEntry(Map.Entry<String, Head> eldest) { return size() > 2048; }
    });

    void clearCache() { heads.clear(); }

    Rules(InputStream list, boolean strict, List<String> own) throws IOException {
        BufferedReader in = new BufferedReader(new InputStreamReader(list, StandardCharsets.UTF_8));
        for (String line; (line = in.readLine()) != null; ) {
            line = line.trim();
            if (line.isEmpty() || line.startsWith("#") || line.startsWith("?") && !strict) continue;
            List<Map<String, Boolean>> phrase = new ArrayList<>();
            if (line.startsWith("?")) line = line.replaceFirst("^\\?\\s*", "");
            if (line.startsWith("!") || line.endsWith("*")) {
                for (String word : line.split("/")) (line.startsWith("!") ? innocent : starts).add(plain(word));
                continue;
            }
            for (String place : line.split("\\s+")) {
                Map<String, Boolean> fits = new HashMap<>();
                for (String word : place.split("/")) fits.merge(plain(word), word.endsWith("~"), Boolean::logicalOr);
                phrase.add(fits);
            }
            add(phrase);
        }
        for (String start : starts) longestStart = Math.max(longestStart, start.length());
        for (String word : own) {
            List<Map<String, Boolean>> phrase = new ArrayList<>();
            for (Matcher m = TOKEN.matcher(word); m.find(); ) phrase.add(Map.of(plain(m.group()), true));
            if (!phrase.isEmpty()) add(phrase);
            if (phrase.size() == 1) innocent.removeAll(phrase.get(0).keySet());
        }
    }

    private void add(List<Map<String, Boolean>> phrase) {
        Phrase entry = new Phrase(phrase);
        phrase.get(0).forEach((word, loose) -> { if (!word.isEmpty()) byFirst.computeIfAbsent(word, k -> new ArrayList<>()).add(entry); });
        if (phrase.size() > 1 && phrase.get(0).containsKey("يا")) {  // often written as one word: يافاشل, يابن
            Map<String, Boolean> joined = new HashMap<>();
            phrase.get(1).forEach((word, loose) -> joined.put(("يا" + word).replace("اا", "ا"), loose));
            List<Map<String, Boolean>> rest = new ArrayList<>(phrase.subList(1, phrase.size()));
            rest.set(0, joined);
            add(rest);
        }
    }

    /** An own word needs two different letters or more, or it would cover almost everything. And it must be able to find itself. */
    static boolean usable(String word) {
        boolean[] works = {false};
        try { new Rules(InputStream.nullInputStream(), false, List.of(word)).find(word, (from, to) -> works[0] = true); } catch (IOException e) { throw new IllegalStateException(e); }
        return works[0] && plain(word).chars().distinct().count() >= 2;
    }

    /** Reports start and end of everything to cover. */
    void find(CharSequence text, BiConsumer<Integer, Integer> found) {
        if (text.length() == 0 || byFirst.isEmpty() && starts.isEmpty()) return;
        List<Word> words = null;
        for (Matcher m = TOKEN.matcher(text); m.find(); ) {
            String token = m.group();
            Head head = token.length() <= MAX_CACHED_WORD ? heads.computeIfAbsent(token, this::classify) : classify(token);
            if (head.word.isEmpty()) continue;
            if (words == null) {
                if (head.phrases.isEmpty()) {
                    if (head.single) found.accept(m.start(), m.end());
                    continue;
                }
                words = new ArrayList<>();  // only a possible multi-word match needs lookahead
            }
            words.add(new Word(head, m.start(), m.end()));
        }
        if (words == null) return;
        Matcher gap = GAP.matcher(text);
        for (int i = 0; i < words.size(); i++) {
            Word first = words.get(i);
            int end = first.head.single ? i : -1;
            for (Phrase phrase : first.head.phrases) {
                int n = phrase.parts.size();
                if (i + n > words.size() || i + n - 1 <= end) continue;
                boolean all = true;
                for (int k = 1; k < n && all; k++) {
                    Word next = words.get(i + k);
                    all = gap.region(words.get(i + k - 1).to, next.from).matches() && next.fits(phrase.parts.get(k));
                }
                if (all) end = i + n - 1;
            }
            if (end >= 0) { found.accept(first.from, words.get(end).to); i = end; }
        }
    }

    private Head classify(String token) {
        String word = plain(token);
        if (word.isEmpty()) return new Head(word, false, List.of());
        Forms forms = forms(word, true);
        boolean alone = Collections.disjoint(forms.tight, innocent);
        boolean single = alone && hasStart(forms.tight);
        List<Phrase> candidates = null;
        for (String form : forms.loose) {
            List<Phrase> entries = byFirst.get(form);
            if (entries == null) continue;
            for (Phrase entry : entries) {
                if (!entry.parts.get(0).get(form) && !forms.tight.contains(form)) continue;
                if (entry.parts.size() == 1) single |= alone;
                else {
                    if (candidates == null) candidates = new ArrayList<>();
                    candidates.add(entry);
                }
            }
        }
        return new Head(word, single, candidates == null ? List.of() : candidates);
    }

    private boolean hasStart(Set<String> forms) {
        // Avoid quadratic substring work on long URLs or pasted paragraphs without spaces.
        if (longestStart == 0) return false;
        for (String form : forms) {
            int limit = Math.min(form.length(), longestStart);
            for (int n = 2; n <= limit; n++) if (starts.contains(form.substring(0, n))) return true;
        }
        return false;
    }

    /** A word may fit several phrases. Compute its non-initial forms only if a phrase reaches it. */
    private static final class Word {
        final Head head;
        final int from, to;
        Forms tail;

        Word(Head head, int from, int to) { this.head = head; this.from = from; this.to = to; }

        boolean fits(Map<String, Boolean> choices) {
            if (tail == null) tail = forms(head.word, false);
            for (String form : tail.loose) {
                Boolean allowEnding = choices.get(form);
                if (allowEnding != null && (allowEnding || tail.tight.contains(form))) return true;
            }
            return false;
        }
    }

    private record Forms(Set<String> tight, Set<String> loose) {}

    /**
     * What an entry may look like for this word: the word itself, with stretched letters cut to one, without a prefix, and
     * if loose without a pronoun ending. Later words of a phrase keep "and": "the son and the dog" is no insult.
     */
    private static Forms forms(String word, boolean first) {
        Set<String> tight = new HashSet<>();
        tight.add(word);
        for (int i = 1; i < word.length(); i++) if (word.charAt(i) == word.charAt(i - 1)) {
            tight.add(STRETCHED.matcher(word).replaceAll("$1$1"));
            tight.add(DOUBLED.matcher(STRETCHED.matcher(word).replaceAll("$1")).replaceAll("$1"));
            break;
        }
        if (word.charAt(0) < 0x600) return new Forms(tight, tight);
        for (String w : List.copyOf(tight)) for (String p : PREFIXES) {
            if (!w.startsWith(p) || w.length() <= p.length() + 1 || !first && "وف".indexOf(p.charAt(0)) >= 0) continue;
            tight.add(w.substring(p.length()));
            if (p.endsWith("ا")) tight.add(w.substring(p.length() - 1));  // يابن is يا ابن
        }
        Set<String> loose = tight;
        for (String w : tight) for (String e : ENDINGS) if (w.endsWith(e) && w.length() > e.length() + 1) {
            if (loose == tight) loose = new HashSet<>(tight);
            loose.add(w.substring(0, w.length() - e.length()));
        }
        return new Forms(tight, loose);
    }

    /** Folds the spellings of a word into one: no harakat, no kashida, no letter more than three times, one kind of alif. */
    static String plain(String word) {
        StringBuilder out = new StringBuilder();
        for (char c : Normalizer.normalize(word, Normalizer.Form.NFKD).toLowerCase(Locale.ROOT).toCharArray()) {
            if (!Character.isLetterOrDigit(c) || c == '\u0640') continue;
            int i = FROM.indexOf(c);
            if (i >= 0) c = TO.charAt(i);
            int n = out.length();
            if (n < 3 || Character.isDigit(c) || out.charAt(n - 1) != c || out.charAt(n - 2) != c || out.charAt(n - 3) != c) out.append(c);
        }
        return out.toString();
    }
}
