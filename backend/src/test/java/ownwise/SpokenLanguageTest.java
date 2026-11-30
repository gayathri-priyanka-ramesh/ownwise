package ownwise;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;

/** Deterministic language checks; the run date is fixed at Sunday 29 November 2026. */
class SpokenLanguageTest {
    static final LocalDate TODAY = LocalDate.of(2026, 11, 29);

    static Optional<LocalDate> first(String text, SpokenDates.Direction direction) {
        List<SpokenDates.Mention> found = SpokenDates.find(text);
        return found.isEmpty() ? Optional.empty() : found.getFirst().resolve(TODAY, null, direction);
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "The warranty expires on 31 March 2028|2028-03-31",
            "ends in two years|2028-11-29",
            "six months from now|2027-05-29",
            "valid till December 2027|2027-12-31",
            "till next December|2027-12-31",
            "for three years from today|2029-11-29",
            "expires on the 5th of January 2029|2029-01-05",
            "the fifteenth of August twenty twenty eight|2028-08-15",
            "by the end of next year|2027-12-31",
            "end of this month|2026-11-30",
            "December end|2026-12-31",
            "15/08/2028|2028-08-15",
            "2027-02-28|2027-02-28",
            "a year from now|2027-11-29",
            "within 18 months|2028-05-29",
            "coming March|2027-03-31",
            "expires on March 31, 2029|2029-03-31",
            "valid till Me 31, 2027|2027-05-31",
            "expires on 31 me 2027|2027-05-31",
            "valid till December 2027 only|2027-12-31",
    })
    void futureDates(String text, String expected) {
        assertThat(first(text, SpokenDates.Direction.FUTURE)).contains(LocalDate.parse(expected));
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "serviced today|2026-11-29",
            "serviced yesterday|2026-11-28",
            "the day before yesterday|2026-11-27",
            "serviced on 20 November|2026-11-20",
            "done on 1st December|2025-12-01",
            "done last Sunday|2026-11-22",
            "on Friday|2026-11-27",
            "two years back|2024-11-29",
            "three weeks ago|2026-11-08",
    })
    void pastDates(String text, String expected) {
        assertThat(first(text, SpokenDates.Direction.PAST)).contains(LocalDate.parse(expected));
    }

    @Test
    void serviceSentencesHaveCompletedAndNextMentions() {
        var found = SpokenDates.find("I got my Indigo bicycle serviced today, next service in six months");
        assertThat(found).hasSize(2);
        assertThat(found.get(0).kind()).isEqualTo(SpokenDates.Kind.DATE);
        assertThat(found.get(1).kind()).isEqualTo(SpokenDates.Kind.INTERVAL);
        assertThat(found.get(1).resolve(TODAY, LocalDate.of(2026, 11, 20), SpokenDates.Direction.FUTURE))
                .contains(LocalDate.of(2027, 5, 20));
        assertThat(SpokenDates.find("next one due in three months")).hasSize(1);
        assertThat(SpokenDates.find("Service done on 1st November, next service on 1st May")).hasSize(2);
    }

    @Test
    void ordinaryWordsAreNotDates() {
        assertThat(SpokenDates.find("It may need a check")).isEmpty();
        assertThat(SpokenDates.find("Add my Redmi Note 13 for 18,999")).isEmpty();
        assertThat(SpokenDates.find("I got a new two wheeler")).isEmpty();
        assertThat(SpokenDates.find("Is my laptop still under warranty?")).isEmpty();
    }

    @Test
    void spelledNumbers() {
        assertThat(SpokenText.withNumbers("thirty two thousand rupees")).isEqualTo("32000 rupees");
        assertThat(SpokenText.withNumbers("eighteen thousand nine hundred ninety nine")).isEqualTo("18999");
        assertThat(SpokenText.withNumbers("one lakh twenty thousand")).isEqualTo("120000");
        assertThat(SpokenText.withNumbers("twenty twenty eight")).isEqualTo("2028");
        assertThat(SpokenText.withNumbers("18,999")).isEqualTo("18999");
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "Yes|APPROVE", "Go ahead|APPROVE", "Haan, save pannunga|APPROVE", "Yeah, that is right|APPROVE",
            "Okay, save it|APPROVE", "Sure|APPROVE", "Correct, go ahead and save|APPROVE",
            "No|REJECT", "No, cancel it|REJECT", "No wait, change the date to 5 January 2029|NONE",
            "I am not sure|NONE", "Yes but change the colour|NONE", "Add a fridge|NONE",
            "No, it was serviced today|NONE", "No, don't save it|REJECT", "Cancel|REJECT",
    })
    void approvals(String text, VoiceIntent.Approval expected) {
        assertThat(VoiceIntent.approval(text)).isEqualTo(expected);
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "Delete my Teal scooter|clarify|delete_asset",
            "Remove the washing machine|add_asset|delete_asset",
            "Rename the Teal scooter to Blue|set_warranty|edit_asset",
            "Change the color of my Amber scooter to black|add_asset|edit_asset",
            "I got my Indigo bicycle serviced today, next service in six months|query_service|record_service",
            "The bedroom AC was serviced yesterday|query_service|record_service",
            "Bicycle servicing was done last Sunday|query_service|record_service",
            "The fridge was repaired today|set_warranty|record_service",
            "When is the next service for my bicycle?|query_service|query_service",
            "Is any service due for my cycle?|clarify|query_service",
            "My washing machine warranty is valid till December 2027|query_warranty|set_warranty",
            "Is my laptop still under warranty?|query_warranty|query_warranty",
            "Set the warranty for my Juniper laptop|set_warranty|set_warranty",
            "Show me all my vehicles|find_assets|find_assets",
            "What appliances do I have in the kitchen?|find_assets|find_assets",
            "Play some music|add_asset|clarify",
            "What is the weather today?|clarify|clarify",
            "Add a fridge|add_asset|add_asset",
            "I bought a new Samsung refrigerator|add_asset|add_asset",
    })
    void intentGuard(String text, String proposed, String expected) {
        assertThat(VoiceIntent.action(text, proposed, !SpokenDates.find(text).isEmpty())).isEqualTo(expected);
    }
}
