package ownwise;

import java.time.DateTimeException;
import java.time.DayOfWeek;
import java.time.Month;
import java.time.YearMonth;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.format.ResolverStyle;
import java.time.temporal.TemporalAdjusters;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.regex.Pattern;

final class WarrantyDates {
    private static final List<DateTimeFormatter> FORMATS = List.of(
            DateTimeFormatter.ISO_LOCAL_DATE,
            format("d MMM uuuu"), format("d MMMM uuuu"),
            format("MMM d uuuu"), format("MMMM d uuuu"));
    static final DateTimeFormatter DISPLAY = DateTimeFormatter.ofPattern("d MMMM uuuu", Locale.ENGLISH);

    private static final String MONTHS =
            "january|february|march|april|may|june|july|august|september|october|november|december";
    private static final String YEAR = "this year|next year|[0-9]{4}";
    private static final String PERIOD = "(?:this|next) (?:week|month|year)";
    private static final String MONTH_END = "(?:end of (?:the )?(" + MONTHS + ")|(" + MONTHS
            + ") end)(?: (?:of |in )?(" + YEAR + "))?";
    private static final Pattern NAMED_MONTH = Pattern.compile(MONTH_END);
    private static final Pattern RELATIVE = Pattern.compile(
            "\\b(?:by (?:the )?)?(?:" + MONTH_END + "|(?:end of (?:the )?)?" + PERIOD
                    + "|end of the (?:week|month|year)|today|tomorrow)\\b");

    private WarrantyDates() {}

    static Optional<LocalDate> resolve(String transcript, String expression, ZoneId zone) {
        return resolve(transcript, expression, LocalDate.now(zone));
    }

    static Optional<LocalDate> resolve(String transcript, String expression, LocalDate today) {
        String spoken = normalize(transcript);
        String extracted = normalize(expression);
        var relative = RELATIVE.matcher(spoken);
        if (relative.find()) {
            String phrase = relative.group();
            String remainder = spoken.substring(0, relative.start()) + spoken.substring(relative.end());
            if (relative.find()) return Optional.empty();
            if (remainder.codePoints().noneMatch(Character::isDigit)) return parse(phrase, today);
            if (RELATIVE.matcher(extracted).find()) return Optional.empty();
        }
        if (!extracted.isEmpty() && extracted.length() <= 100
                && Pattern.compile("(?<![\\p{L}\\p{N}])" + Pattern.quote(extracted) + "(?![\\p{L}\\p{N}])")
                        .matcher(spoken).find()) {
            return parse(extracted, today);
        }
        return Optional.empty();
    }

    static Optional<LocalDate> parse(String expression, LocalDate today) {
        String normalized = normalize(expression).replaceFirst("^by (?:the )?", "");
        var named = NAMED_MONTH.matcher(normalized);
        if (named.matches()) {
            String name = named.group(1) != null ? named.group(1) : named.group(2);
            Month month = Month.valueOf(name.toUpperCase(Locale.ENGLISH));
            String year = named.group(3);
            int yearNumber = switch (year == null ? "" : year) {
                case "" -> today.getYear() + (month.getValue() < today.getMonthValue() ? 1 : 0);
                case "this year" -> today.getYear();
                case "next year" -> today.getYear() + 1;
                default -> Integer.parseInt(year);
            };
            return yearNumber >= 1 && yearNumber <= 9999
                    ? Optional.of(YearMonth.of(yearNumber, month).atEndOfMonth()) : Optional.empty();
        }
        switch (normalized.replaceFirst("^end of (?:the )?", "")) {
            case "today": return Optional.of(today);
            case "yesterday": return Optional.of(today.minusDays(1));
            case "tomorrow": return Optional.of(today.plusDays(1));
            case "this week", "week": return Optional.of(today.with(TemporalAdjusters.nextOrSame(DayOfWeek.SUNDAY)));
            case "next week": return Optional.of(today.with(TemporalAdjusters.nextOrSame(DayOfWeek.SUNDAY)).plusWeeks(1));
            case "this month", "month": return Optional.of(YearMonth.from(today).atEndOfMonth());
            case "next month": return Optional.of(YearMonth.from(today).plusMonths(1).atEndOfMonth());
            case "this year", "year": return Optional.of(today.with(TemporalAdjusters.lastDayOfYear()));
            case "next year": return Optional.of(today.plusYears(1).with(TemporalAdjusters.lastDayOfYear()));
            default: break;
        }
        for (var formatter : FORMATS) {
            try {
                var date = LocalDate.parse(normalized, formatter);
                if (date.getYear() >= 1 && date.getYear() <= 9999) return Optional.of(date);
            } catch (DateTimeException ignored) {
                // Try the next explicit format.
            }
        }
        return Optional.empty();
    }

    static String normalize(String text) {
        return text.strip().toLowerCase(Locale.ENGLISH)
                .replaceAll("(?<=\\d)(st|nd|rd|th)\\b", "")
                .replace(',', ' ').replaceAll("[.!?]+$", "").replaceAll("\\s+", " ").strip();
    }

    private static DateTimeFormatter format(String pattern) {
        return new java.time.format.DateTimeFormatterBuilder().parseCaseInsensitive()
                .appendPattern(pattern).toFormatter(Locale.ENGLISH).withResolverStyle(ResolverStyle.STRICT);
    }
}
