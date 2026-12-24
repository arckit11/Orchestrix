package io.orchestrix.worker.document;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class TextSummarizerTest {

    private static final List<String> PAGES = List.of(
            "Bees\nBees collect pollen from flowers in spring. The weather was mild that year.",
            "Healthy bees pollinate flowers and keep orchards productive. Someone left a gate open yesterday.");

    @Test
    @DisplayName("Keywords are the most frequent meaningful words")
    void keywords() {
        assertThat(TextSummarizer.keywords(PAGES, 2))
                .extracting(TextSummarizer.Keyword::word).containsExactly("bees", "flowers");
    }

    @Test
    @DisplayName("The summary picks the sentences about the main subject, in order, with their page")
    void summary() {
        assertThat(TextSummarizer.summary(PAGES, 2)).containsExactly(
                new TextSummarizer.Sentence(1, "Bees collect pollen from flowers in spring."),
                new TextSummarizer.Sentence(2, "Healthy bees pollinate flowers and keep orchards productive."));
    }

    @Test
    @DisplayName("Words split across lines are rejoined and headings stay apart")
    void sentences() {
        assertThat(TextSummarizer.sentences("Opening hours\nThe library opens in the morn-\ning. It closes late."))
                .containsExactly("Opening hours", "The library opens in the morning.", "It closes late.");
    }

    @Test
    @DisplayName("A blank line in the middle of a sentence does not cut it")
    void blankLineInsideSentence() {
        assertThat(TextSummarizer.sentences("Return books through the box\n\nbeside the door.\n\nThank you."))
                .containsExactly("Return books through the box beside the door.", "Thank you.");
    }

    @Test
    @DisplayName("A plural is counted with its singular")
    void plurals() {
        assertThat(TextSummarizer.keywords(List.of("Books, book, books and glass."), 1))
                .containsExactly(new TextSummarizer.Keyword("book", 3));
    }

    @Test
    @DisplayName("Empty text gives an empty report")
    void empty() {
        assertThat(TextSummarizer.keywords(List.of(""), 5)).isEmpty();
        assertThat(TextSummarizer.summary(List.of(""), 5)).isEmpty();
    }
}
