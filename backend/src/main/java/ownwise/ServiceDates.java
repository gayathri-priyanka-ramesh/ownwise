package ownwise;

import java.time.LocalDate;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.regex.Pattern;

final class ServiceDates {
    private static final List<String> NUMBERS = List.of("zero", "one", "two", "three", "four", "five", "six",
            "seven", "eight", "nine", "ten", "eleven", "twelve");
    private static final Pattern INTERVAL = Pattern.compile("(?:in )?(\\d{1,3}|[a-z]+) (days?|weeks?|months?|years?)");

    private ServiceDates() {}

    static boolean stated(String transcript, String expression) {
        String normalized = WarrantyDates.normalize(expression);
        return !normalized.isEmpty() && Pattern.compile("(?<![\\p{L}\\p{N}])" + Pattern.quote(normalized)
                + "(?![\\p{L}\\p{N}])").matcher(WarrantyDates.normalize(transcript)).find();
    }

    static boolean isInterval(String expression) {
        return INTERVAL.matcher(WarrantyDates.normalize(expression)).matches();
    }

    static Optional<LocalDate> next(String expression, LocalDate completed, LocalDate today) {
        var interval = INTERVAL.matcher(WarrantyDates.normalize(expression));
        if (!interval.matches()) {
            return WarrantyDates.parse(expression, today).filter(date -> !date.isBefore(completed));
        }
        String amount = interval.group(1).toLowerCase(Locale.ROOT);
        int count = Character.isDigit(amount.charAt(0)) ? Integer.parseInt(amount) : NUMBERS.indexOf(amount);
        if (count < 1) return Optional.empty();
        LocalDate result = switch (interval.group(2).charAt(0)) {
            case 'd' -> completed.plusDays(count);
            case 'w' -> completed.plusWeeks(count);
            case 'm' -> completed.plusMonths(count);
            case 'y' -> completed.plusYears(count);
            default -> throw new IllegalStateException("Invalid interval unit");
        };
        return result.getYear() <= 9999 ? Optional.of(result) : Optional.empty();
    }
}
