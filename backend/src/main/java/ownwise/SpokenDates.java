package ownwise;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.Month;
import java.time.YearMonth;
import java.time.temporal.TemporalAdjusters;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.regex.MatchResult;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Finds calendar expressions in a spoken transcript and resolves them deterministically.
 * The language model may suggest which words are dates; this class decides what they mean.
 */
final class SpokenDates {
    enum Direction { PAST, FUTURE }
    enum Kind { DATE, INTERVAL }

    /** A date or interval found in the transcript; start/end index the number-normalized text. */
    record Mention(int start, int end, String text, Kind kind, Resolver resolver) {
        Optional<LocalDate> resolve(LocalDate today, LocalDate anchor, Direction direction) {
            return resolver.resolve(today, anchor, direction).filter(d -> d.getYear() >= 1 && d.getYear() <= 9999);
        }
    }

    @FunctionalInterface
    interface Resolver { Optional<LocalDate> resolve(LocalDate today, LocalDate anchor, Direction direction); }

    private static final String MONTH = "(january|february|march|april|may|june|july|august|september|october|november|december"
            + "|jan|feb|mar|apr|jun|jul|aug|sep|sept|oct|nov|dec)";
    private static final String WEEKDAY = "(monday|tuesday|wednesday|thursday|friday|saturday|sunday)";
    private static final String UNIT = "(day|week|month|year)s?";
    private static final String AMOUNT = "(\\d{1,4}|a|an|another|one|couple of)";

    private record Rule(Pattern pattern, Kind kind, java.util.function.Function<MatchResult, Resolver> build) {}
    private static final List<Rule> RULES = new ArrayList<>();

    private static void rule(String regex, Kind kind, java.util.function.Function<MatchResult, Resolver> build) {
        RULES.add(new Rule(Pattern.compile("(?<![\\p{L}\\p{N}])(?:" + regex + ")(?![\\p{L}\\p{N}])"), kind, build));
    }

    static {
        // Order matters: earlier rules win overlapping spans.
        rule("(\\d{4})-(\\d{2})-(\\d{2})", Kind.DATE, m -> fixed(num(m, 1), num(m, 2), num(m, 3)));
        rule("(\\d{1,2})/(\\d{1,2})/(\\d{4})", Kind.DATE, m -> fixed(num(m, 3), num(m, 2), num(m, 1)));
        rule("(?:the )?(\\d{1,2}) (?:of )?" + MONTH + "(?: (\\d{4}))?", Kind.DATE,
                m -> dayMonth(num(m, 1), month(m.group(2)), m.group(3)));
        rule(MONTH + " (?:the )?(\\d{1,2})(?: (\\d{4}))?", Kind.DATE,
                m -> dayMonth(num(m, 2), month(m.group(1)), m.group(3)));
        rule("(?:by )?(?:the )?end of (?:the )?(next|this|coming) (week|month|year)", Kind.DATE,
                m -> periodEnd(m.group(1), m.group(2)));
        rule("(?:by )?(?:the )?end of (?:the )?(week|month|year)", Kind.DATE, m -> periodEnd("this", m.group(1)));
        rule("(?:by )?(?:the )?(?:end of (?:the )?)?(next|coming) " + MONTH + "(?: end)?", Kind.DATE,
                m -> m.group(1).equals("coming") ? upcomingMonthEnd(month(m.group(2))) : monthEnd(month(m.group(2)), "next"));
        rule("(?:by )?(?:the )?(?:end of (?:the )?)?" + MONTH + "(?: end)?(?: (?:of |in )?(\\d{4}|this year|next year))?",
                Kind.DATE, m -> monthEnd(month(m.group(1)), m.group(2)));
        rule("(next|this) (week|month|year)(?! (?:on|at))", Kind.DATE, m -> periodEnd(m.group(1), m.group(2)));
        rule(AMOUNT + " " + UNIT + " (?:ago|back|before)", Kind.DATE,
                m -> (t, a, d) -> shift(t, amount(m.group(1)), m.group(2), -1));
        rule("(?:in |after |within |for |every |extended by |by |till |until )?(?:another |the next |next )?" + AMOUNT
                + " " + UNIT + "(?: (?:from|after) (?:now|today|that|then|this|purchase|the service|service))?(?: later| from now| from today| time)?",
                Kind.INTERVAL, m -> (t, a, d) -> shift(a == null ? t : a, amount(m.group(1)), m.group(2), 1));
        rule("(?:the )?day before yesterday", Kind.DATE, m -> (t, a, d) -> Optional.of(t.minusDays(2)));
        rule("(?:the )?day after tomorrow", Kind.DATE, m -> (t, a, d) -> Optional.of(t.plusDays(2)));
        rule("yesterday", Kind.DATE, m -> (t, a, d) -> Optional.of(t.minusDays(1)));
        rule("today|right now", Kind.DATE, m -> (t, a, d) -> Optional.of(t));
        rule("tomorrow", Kind.DATE, m -> (t, a, d) -> Optional.of(t.plusDays(1)));
        rule("(last|this|on|past|coming|next) " + WEEKDAY, Kind.DATE, m -> weekday(m.group(1), m.group(2)));
    }

    private SpokenDates() {}

    static List<Mention> find(String transcript) {
        String text = numberText(transcript);
        List<Mention> found = new ArrayList<>();
        for (Rule rule : RULES) {
            Matcher m = rule.pattern().matcher(text);
            while (m.find()) {
                int start = m.start(), end = m.end();
                if (found.stream().anyMatch(x -> start < x.end() && end > x.start())) continue;
                // "may" is a month only next to a day or year; the verb "it may" is not a date.
                if (rule.kind() == Kind.DATE && m.group().replaceFirst("^(?:by )?(?:the )?", "").equals("may")) continue;
                found.add(new Mention(start, end, m.group(), rule.kind(), rule.build().apply(m.toMatchResult())));
            }
        }
        found.sort(Comparator.comparingInt(Mention::start));
        return found;
    }

    static String numberText(String transcript) {
        // Speech recognition often hears the month "May" as "me": "me 31 2027", "31 me 2027".
        return SpokenText.withNumbers(transcript).replaceAll("\\bme (\\d{1,2})\\b", "may $1")
                .replaceAll("\\b(\\d{1,2}) (?:of )?me (\\d{4})\\b", "$1 may $2");
    }

    private static int num(MatchResult m, int group) { return Integer.parseInt(m.group(group)); }

    private static Month month(String name) {
        String key = name.substring(0, 3).toUpperCase(Locale.ENGLISH);
        for (Month month : Month.values()) if (month.name().startsWith(key)) return month;
        throw new IllegalArgumentException(name);
    }

    private static int amount(String text) {
        return switch (text) {
            case "a", "an", "another", "one" -> 1;
            case "couple of" -> 2;
            default -> Integer.parseInt(text);
        };
    }

    private static Optional<LocalDate> shift(LocalDate from, int count, String unit, int sign) {
        if (count < 1 || count > 100) return Optional.empty();
        long n = (long) count * sign;
        return Optional.of(switch (unit.charAt(0)) {
            case 'd' -> from.plusDays(n);
            case 'w' -> from.plusWeeks(n);
            case 'm' -> from.plusMonths(n);
            default -> from.plusYears(n);
        });
    }

    private static Resolver fixed(int year, int month, int day) {
        return (t, a, d) -> {
            try { return Optional.of(LocalDate.of(year, month, day)); }
            catch (java.time.DateTimeException error) { return Optional.empty(); }
        };
    }

    private static Resolver dayMonth(int day, Month month, String year) {
        return (t, a, d) -> {
            try {
                if (year != null) return Optional.of(LocalDate.of(Integer.parseInt(year), month, day));
                LocalDate thisYear = LocalDate.of(t.getYear(), month, Math.min(day, month.length(t.isLeapYear())));
                if (day > month.maxLength()) return Optional.empty();
                if (d == Direction.PAST) return Optional.of(thisYear.isAfter(t) ? thisYear.minusYears(1) : thisYear);
                return Optional.of(thisYear.isBefore(t) ? thisYear.plusYears(1) : thisYear);
            } catch (java.time.DateTimeException error) {
                return Optional.empty();
            }
        };
    }

    private static Resolver monthEnd(Month month, String year) {
        return (t, a, d) -> {
            int y;
            if (year == null) {
                if (d == Direction.PAST) y = month.getValue() > t.getMonthValue() ? t.getYear() - 1 : t.getYear();
                else y = month.getValue() < t.getMonthValue() ? t.getYear() + 1 : t.getYear();
            } else y = switch (year) {
                case "this year" -> t.getYear();
                case "next year" -> t.getYear() + 1;
                // "Next December" means the one after the coming occurrence's calendar year.
                case "next" -> t.getYear() + 1;
                default -> Integer.parseInt(year);
            };
            return Optional.of(YearMonth.of(y, month).atEndOfMonth());
        };
    }

    private static Resolver upcomingMonthEnd(Month month) {
        Resolver base = monthEnd(month, null);
        return (t, a, d) -> base.resolve(t, a, Direction.FUTURE);
    }

    private static Resolver periodEnd(String which, String unit) {
        boolean next = !which.equals("this");
        return (t, a, d) -> Optional.of(switch (unit) {
            case "week" -> t.with(TemporalAdjusters.nextOrSame(DayOfWeek.SUNDAY)).plusWeeks(next ? 1 : 0);
            case "month" -> YearMonth.from(t).plusMonths(next ? 1 : 0).atEndOfMonth();
            default -> t.plusYears(next ? 1 : 0).with(TemporalAdjusters.lastDayOfYear());
        });
    }

    private static Resolver weekday(String which, String name) {
        DayOfWeek day = DayOfWeek.valueOf(name.toUpperCase(Locale.ENGLISH));
        return (t, a, d) -> Optional.of(switch (which) {
            case "last", "past" -> t.with(TemporalAdjusters.previous(day));
            case "next", "coming" -> t.with(TemporalAdjusters.next(day));
            default -> d == Direction.PAST ? t.with(TemporalAdjusters.previousOrSame(day)) : t.with(TemporalAdjusters.nextOrSame(day));
        });
    }
}
