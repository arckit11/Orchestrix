package io.orchestrix.worker.document;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Keywords and an extractive summary, computed locally: it counts which words recur and picks the
 * existing sentences that use the most of them. It does not write new text. Tuned for English.
 */
public final class TextSummarizer {

    public record Keyword(String word, int count) {
    }

    /** {@code page} starts at 1. */
    public record Sentence(int page, String text) {
    }

    private static final Pattern WORD = Pattern.compile("\\p{L}[\\p{L}'’-]*");
    private static final Pattern SENTENCE_END = Pattern.compile("(?<=[.!?])\\s+(?=[\\p{Lu}\\p{N}\"“(])");
    private static final Set<String> STOP_WORDS = Set.of(("a about above after again against all also am an and another any anyone "
            + "are as at be because been before being below between both but by can cannot could did do does doing "
            + "down during each every few for from further had has have having he her here hers him his how however i if "
            + "in into is it its itself just many may me might more most must my never no nor not now of off on once one only "
            + "or other our ours out over own per same shall she should so some such than that the their theirs "
            + "them then there these they this those through thus to too two under until up upon us very was we "
            + "were what when where which while who whom why will with within without would you your yours")
            .split(" "));

    private TextSummarizer() {
    }

    public static int countWords(String text) {
        return (int) WORD.matcher(text).results().count();
    }

    /** The most frequent meaningful words, most frequent first. */
    public static List<Keyword> keywords(List<String> pages, int limit) {
        Map<String, Integer> counts = frequencies(pages);
        // "books" is counted with "book" when both occur
        for (String word : List.copyOf(counts.keySet())) {
            String singular = word.endsWith("s") ? word.substring(0, word.length() - 1) : null;
            if (singular != null && counts.containsKey(singular)) {
                counts.merge(singular, counts.remove(word), Integer::sum);
            }
        }
        return counts.entrySet().stream()
                .sorted(Map.Entry.<String, Integer>comparingByValue().reversed()
                        .thenComparing(Map.Entry.comparingByKey()))
                .limit(limit)
                .map(e -> new Keyword(e.getKey(), e.getValue()))
                .toList();
    }

    /** Up to {@code limit} sentences that best represent the text, in the order they appear. */
    public static List<Sentence> summary(List<String> pages, int limit) {
        Map<String, Integer> frequencies = frequencies(pages);
        record Scored(int position, double score, Sentence sentence) {
        }
        List<Scored> scored = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        for (int page = 0; page < pages.size(); page++) {
            for (String sentence : sentences(pages.get(page))) {
                List<String> words = words(sentence);
                // Fragments and run-ons, such as tables, make poor summary sentences
                if (words.size() < 6 || words.size() > 60 || !seen.add(sentence.toLowerCase(Locale.ROOT))) {
                    continue;
                }
                double total = words.stream().distinct()
                        .mapToInt(word -> frequencies.getOrDefault(word, 0)).sum();
                scored.add(new Scored(scored.size(), total / Math.sqrt(words.size()),
                        new Sentence(page + 1, sentence)));
            }
        }
        return scored.stream()
                .sorted(Comparator.comparingDouble(Scored::score).reversed())
                .limit(limit)
                .sorted(Comparator.comparingInt(Scored::position))
                .map(Scored::sentence)
                .toList();
    }

    static List<String> sentences(String text) {
        // PDF text breaks at every visual line: rejoin hyphenated words, and keep headings apart
        String[] lines = text.replaceAll("(\\p{L})-\\n(\\p{Ll})", "$1$2").split("\\n");
        List<String> blocks = new ArrayList<>();
        StringBuilder block = new StringBuilder();
        for (int i = 0; i < lines.length; i++) {
            String line = lines[i].strip();
            block.append(line).append(' ');
            String next = nextLine(lines, i);
            // Character recognition can leave a blank line inside a sentence, which goes on in lower case
            boolean continues = next.matches("^\\p{Ll}.*");
            boolean heading = line.length() < 45 && !line.matches(".*[.!?,;:]$")
                    && i + 1 < lines.length && lines[i + 1].strip().matches("^\\p{Lu}.*");
            if ((line.isEmpty() && !continues) || heading) {
                blocks.add(block.toString());
                block.setLength(0);
            }
        }
        blocks.add(block.toString());
        return blocks.stream()
                .map(b -> b.replaceAll("\\s+", " ").strip())
                .filter(b -> !b.isEmpty())
                .flatMap(SENTENCE_END::splitAsStream)
                .toList();
    }

    /** The next line that is not blank, or an empty string. */
    private static String nextLine(String[] lines, int index) {
        for (int i = index + 1; i < lines.length; i++) {
            if (!lines[i].isBlank()) {
                return lines[i].strip();
            }
        }
        return "";
    }

    private static Map<String, Integer> frequencies(List<String> pages) {
        Map<String, Integer> frequencies = new HashMap<>();
        pages.forEach(page -> words(page).stream()
                .filter(word -> word.length() > 2 && !STOP_WORDS.contains(word))
                .forEach(word -> frequencies.merge(word, 1, Integer::sum)));
        return frequencies;
    }

    private static List<String> words(String text) {
        return WORD.matcher(text).results().map(m -> m.group().toLowerCase(Locale.ROOT)).toList();
    }
}
