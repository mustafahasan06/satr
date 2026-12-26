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
    private final Map<String, List<List<Map<String, Boolean>>>> byFirst = new HashMap<>();
    private final Set<String> starts = new HashSet<>();  // words that count with every ending
    private final Set<String> innocent = new HashSet<>();  // words that only look like a listed word with a prefix

    Rules(InputStream list, boolean strict, List<String> own) throws IOException {
        BufferedReader in = new BufferedReader(new InputStreamReader(list, StandardCharsets.UTF_8));
        for (String line; (line = in.readLine()) != null; ) {
            line = line.trim();
            if (line.isEmpty() || line.startsWith("#") || line.startsWith("?") && !strict) continue;
            List<Map<String, Boolean>> phrase = new ArrayList<>();
            line = line.replaceFirst("^\\?\\s*", "");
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
        for (String word : own) {
            List<Map<String, Boolean>> phrase = new ArrayList<>();
            for (Matcher m = TOKEN.matcher(word); m.find(); ) phrase.add(Map.of(plain(m.group()), true));
            if (!phrase.isEmpty()) add(phrase);
            if (phrase.size() == 1) innocent.removeAll(phrase.get(0).keySet());
        }
    }

    private void add(List<Map<String, Boolean>> phrase) {
        phrase.get(0).forEach((word, loose) -> { if (!word.isEmpty()) byFirst.computeIfAbsent(word, k -> new ArrayList<>()).add(phrase); });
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
        if (byFirst.isEmpty() && starts.isEmpty()) return;
        List<String> words = new ArrayList<>();
        List<int[]> at = new ArrayList<>();
        for (Matcher m = TOKEN.matcher(text); m.find(); ) {
            String w = plain(m.group());
            if (w.isEmpty()) continue;
            words.add(w);
            at.add(new int[] {m.start(), m.end()});
        }
        Map<String, Set<String>> bare = new HashMap<>(), stems = new HashMap<>();
        for (int i = 0; i < words.size(); i++) {
            int end = -1;
            Set<String> tight = forms(words.get(i), true, false);
            boolean alone = Collections.disjoint(tight, innocent);
            for (String form : tight) for (int n = 2; alone && n <= form.length(); n++) if (starts.contains(form.substring(0, n))) end = i;
            for (String form : forms(words.get(i), true, true)) {
                for (List<Map<String, Boolean>> phrase : byFirst.getOrDefault(form, List.of())) {
                    int n = phrase.size();
                    if (i + n > words.size() || i + n - 1 <= end || n == 1 && !alone) continue;
                    boolean all = phrase.get(0).get(form) || tight.contains(form);
                    for (int k = 1; k < n && all; k++) {
                        Map<String, Boolean> fits = phrase.get(k);
                        Set<String> without = bare.computeIfAbsent(words.get(i + k), w -> forms(w, false, false));
                        all = GAP.matcher(text.subSequence(at.get(i + k - 1)[1], at.get(i + k)[0])).matches()
                                && stems.computeIfAbsent(words.get(i + k), w -> forms(w, false, true)).stream()
                                        .anyMatch(f -> fits.containsKey(f) && (fits.get(f) || without.contains(f)));
                    }
                    if (all) end = i + n - 1;
                }
            }
            if (end >= 0) { found.accept(at.get(i)[0], at.get(end)[1]); i = end; }
        }
    }

    /**
     * What an entry may look like for this word: the word itself, with stretched letters cut to one, without a prefix, and
     * if loose without a pronoun ending. Later words of a phrase keep "and": "the son and the dog" is no insult.
     */
    private static Set<String> forms(String word, boolean first, boolean loose) {
        Set<String> all = new HashSet<>(Set.of(word));
        all.add(STRETCHED.matcher(word).replaceAll("$1$1"));
        all.add(DOUBLED.matcher(STRETCHED.matcher(word).replaceAll("$1")).replaceAll("$1"));
        if (word.charAt(0) < 0x600) return all;
        for (String w : List.copyOf(all)) for (String p : PREFIXES) {
            if (!w.startsWith(p) || w.length() <= p.length() + 1 || !first && "وف".indexOf(p.charAt(0)) >= 0) continue;
            all.add(w.substring(p.length()));
            if (p.endsWith("ا")) all.add(w.substring(p.length() - 1));  // يابن is يا ابن
        }
        if (loose) for (String w : List.copyOf(all)) for (String e : ENDINGS) if (w.endsWith(e) && w.length() > e.length() + 1) all.add(w.substring(0, w.length() - e.length()));
        return all;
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
