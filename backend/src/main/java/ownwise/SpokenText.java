package ownwise;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;

/** Normalizes spoken transcripts: lower case, plain punctuation and spelled numbers as digits. */
final class SpokenText {
    private static final Map<String, Integer> UNITS = Map.ofEntries(
            Map.entry("zero", 0), Map.entry("one", 1), Map.entry("two", 2), Map.entry("three", 3),
            Map.entry("four", 4), Map.entry("five", 5), Map.entry("six", 6), Map.entry("seven", 7),
            Map.entry("eight", 8), Map.entry("nine", 9), Map.entry("ten", 10), Map.entry("eleven", 11),
            Map.entry("twelve", 12), Map.entry("thirteen", 13), Map.entry("fourteen", 14), Map.entry("fifteen", 15),
            Map.entry("sixteen", 16), Map.entry("seventeen", 17), Map.entry("eighteen", 18), Map.entry("nineteen", 19));
    private static final Map<String, Integer> TENS = Map.of("twenty", 20, "thirty", 30, "forty", 40, "fifty", 50,
            "sixty", 60, "seventy", 70, "eighty", 80, "ninety", 90);
    private static final Map<String, Integer> ORDINALS = Map.ofEntries(
            Map.entry("first", 1), Map.entry("second", 2), Map.entry("third", 3), Map.entry("fourth", 4),
            Map.entry("fifth", 5), Map.entry("sixth", 6), Map.entry("seventh", 7), Map.entry("eighth", 8),
            Map.entry("ninth", 9), Map.entry("tenth", 10), Map.entry("eleventh", 11), Map.entry("twelfth", 12),
            Map.entry("thirteenth", 13), Map.entry("fourteenth", 14), Map.entry("fifteenth", 15),
            Map.entry("sixteenth", 16), Map.entry("seventeenth", 17), Map.entry("eighteenth", 18),
            Map.entry("nineteenth", 19), Map.entry("twentieth", 20), Map.entry("thirtieth", 30));
    private static final Map<String, Integer> SCALES = Map.of("hundred", 100, "thousand", 1000, "lakh", 100_000,
            "lakhs", 100_000, "lac", 100_000, "million", 1_000_000, "crore", 10_000_000);
    private static final Pattern GROUPED_DIGITS = Pattern.compile("(?<=\\d),(?=\\d{2,3}\\b)");

    private SpokenText() {}

    /** Lower-case words and digits separated by single spaces; keeps '/', '-' and '.' inside numbers. */
    static String normalize(String text) {
        String value = text == null ? "" : text.toLowerCase(Locale.ENGLISH)
                .replace('’', '\'').replace("₹", " rupees ").replace("&", " and ");
        value = GROUPED_DIGITS.matcher(value).replaceAll("");
        value = value.replaceAll("(?<=\\d)(st|nd|rd|th)\\b", "");
        value = value.replaceAll("(?<!\\d)[./-]|[./-](?!\\d)", " ");
        value = value.replaceAll("'s\\b", "").replace("'", "");
        value = value.replaceAll("[^\\p{L}\\p{N}/.\\- ]+", " ");
        return value.replaceAll("\\s+", " ").strip();
    }

    /** Normalized text with spelled cardinals, ordinals and years converted to digits. */
    static String withNumbers(String text) {
        String[] words = normalize(text).split(" ");
        List<String> out = new ArrayList<>();
        for (int i = 0; i < words.length; ) {
            // Spoken years such as "twenty twenty eight" or "nineteen ninety".
            int year = spokenYear(words, i);
            if (year > 0) {
                out.add(Integer.toString(year));
                i += yearLength(words, i);
                continue;
            }
            long total = 0;
            long current = 0;
            int j = i;
            boolean any = false;
            Integer ordinal = null;
            while (j < words.length) {
                String w = words[j];
                if (UNITS.containsKey(w)) { current += UNITS.get(w); any = true; }
                else if (TENS.containsKey(w)) { current += TENS.get(w); any = true; }
                else if (ORDINALS.containsKey(w)) { current += ORDINALS.get(w); any = true; ordinal = 1; j++; break; }
                else if (w.equals("hundred") && any) { current = Math.max(1, current) * 100; }
                else if (SCALES.containsKey(w) && (any || current > 0)) {
                    total += Math.max(1, current) * SCALES.get(w);
                    current = 0;
                }
                else if (w.equals("and") && any && j + 1 < words.length
                        && (UNITS.containsKey(words[j + 1]) || TENS.containsKey(words[j + 1]))) { /* "hundred and five" */ }
                else if (w.matches("\\d{1,3}") && j + 1 < words.length && SCALES.containsKey(words[j + 1])
                        && !any) {
                    current = Long.parseLong(w);
                    any = true;
                }
                else break;
                j++;
            }
            if (any) {
                out.add(Long.toString(total + current));
                i = Math.max(j, i + 1);
                if (ordinal != null && i < words.length && words[i].equals("of")) { /* keep "of" */ }
            } else {
                out.add(words[i]);
                i++;
            }
        }
        return String.join(" ", out);
    }

    private static int spokenYear(String[] w, int i) {
        if (i + 1 >= w.length) return 0;
        Integer century = switch (w[i]) { case "twenty" -> 20; case "nineteen" -> 19; default -> null; };
        if (century == null) return 0;
        if (w[i + 1].equals("hundred")) return 0;
        Integer tens = TENS.get(w[i + 1]);
        if (tens != null) {
            int unit = i + 2 < w.length && UNITS.containsKey(w[i + 2]) && UNITS.get(w[i + 2]) < 10 ? UNITS.get(w[i + 2]) : 0;
            return century * 100 + tens + unit;
        }
        Integer teen = UNITS.get(w[i + 1]);
        if (teen != null && teen >= 10) return century * 100 + teen;
        return 0;
    }

    private static int yearLength(String[] w, int i) {
        if (TENS.containsKey(w[i + 1]) && i + 2 < w.length && UNITS.containsKey(w[i + 2]) && UNITS.get(w[i + 2]) < 10) return 3;
        return 2;
    }

    /** True when the normalized phrase occurs as whole words in the normalized text. */
    static boolean contains(String normalizedText, String phrase) {
        String p = normalize(phrase);
        if (p.isEmpty()) return false;
        return Pattern.compile("(?<![\\p{L}\\p{N}])" + Pattern.quote(p) + "(?:s|es)?(?![\\p{L}\\p{N}])")
                .matcher(normalizedText).find();
    }
}
