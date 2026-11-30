package ownwise;

import com.fasterxml.jackson.databind.JsonNode;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Builds a reviewable product profile from an "add" utterance. Values proposed by the model are kept only
 * when they were actually spoken; missing values are recovered from common spoken patterns
 * ("Samsung refrigerator", "Daikin brand", "from Croma for 32,000 rupees", "in my bathroom").
 */
final class ProductMentions {
    record Product(String phrase, List<ProductCatalog.Match> matches) {}

    static final Set<String> COLORS = Set.of("red", "blue", "green", "black", "white", "silver", "grey", "gray",
            "yellow", "orange", "pink", "purple", "brown", "gold", "golden", "maroon", "beige", "cream", "navy");
    private static final Set<String> STOP = Set.of("my", "a", "an", "the", "new", "our", "his", "her", "their", "add",
            "added", "bought", "buy", "got", "purchased", "for", "of", "oru", "puthu", "naan", "one", "this", "that",
            "please", "umm", "um", "uh", "and", "also", "another", "brand", "in", "to", "from", "with", "i", "we", "is", "it");
    private static final Set<String> DESCRIPTORS = Set.of("old", "big", "small", "large", "second", "used", "latest",
            "good", "nice", "cheap", "expensive", "portable", "smart", "electric", "automatic", "manual", "front", "top",
            "load", "double", "single", "door", "wall", "mounted", "kitchen", "bedroom", "bathroom", "hall", "office",
            "spare", "extra", "family", "home", "house", "gas", "petrol", "diesel", "battery", "cordless", "wireless",
            "mini", "table", "standing", "tower", "split", "window", "inverter", "fully", "semi", "kids", "baby", "some");
    private static final Pattern ROOM = Pattern.compile(
            "\\b(?:in|for|to|at|inside|into) (?:my |the |our |a )?(master bedroom|guest room|living room|dining room|drawing room|kids room|pooja room|puja room|store room|utility room|bedroom|kitchen|bathroom|hall|garage|balcony|study|office|terrace|garden|utility|parking|porch|basement|attic)\\b");
    private static final Pattern STORES = Pattern.compile(
            "\\b(amazon|flipkart|croma|reliance digital|reliance|vijay sales|myntra|meesho|tata cliq|poorvika|sangeetha|showroom|ikea|decathlon|jiomart|snapdeal|nykaa|big bazaar|dmart|local shop|shop|dealer)\\b");

    private ProductMentions() {}

    static Optional<Product> product(ProductCatalog catalog, String transcript) {
        String text = SpokenText.normalize(transcript);
        String bestPhrase = null;
        for (var category : catalog.contents.path("categories")) {
            for (var product : category.path("products")) {
                List<String> names = new ArrayList<>();
                names.add(product.path("name").asText());
                product.path("aliases").forEach(alias -> names.add(alias.asText()));
                for (String name : names) {
                    if (SpokenText.contains(text, name) && (bestPhrase == null || name.length() > bestPhrase.length())) bestPhrase = name;
                }
            }
        }
        // "Two wheeler" is everyday Indian English for a scooter or motorcycle.
        if (bestPhrase == null && text.matches(".*\\btwo wheelers?\\b.*")) bestPhrase = "scooter";
        if (bestPhrase == null) return Optional.empty();
        return Optional.of(new Product(bestPhrase, catalog.matches(bestPhrase)));
    }

    static boolean spoken(String transcript, String value) {
        return value != null && !value.isBlank() && SpokenText.contains(SpokenText.normalize(transcript), value);
    }

    /** Fills brand, model, color, location, price, currency, source and purchase date for an add request. */
    static Map<String, String> profile(String transcript, String productPhrase, JsonNode model, LocalDate today) {
        var profile = new LinkedHashMap<String, String>();
        for (String field : List.of("brand", "model", "color", "nickname", "location", "purchaseSource")) {
            String value = model.path(field).asText("").strip();
            if (value.length() <= 120 && spoken(transcript, value)
                    && (productPhrase == null || !SpokenText.normalize(value).equals(SpokenText.normalize(productPhrase)))) {
                profile.put(field, value);
            }
        }
        String text = SpokenText.normalize(transcript);
        if (!profile.containsKey("brand") && productPhrase != null) brandBeforeProduct(transcript, productPhrase, profile);
        if (!profile.containsKey("brand")) {
            Matcher named = Pattern.compile("(?i)\\b([A-Z][\\w-]+(?: [A-Z][\\w-]+)?) brand\\b|\\bbrand (?:is |name is )?([A-Z][\\w-]+)")
                    .matcher(transcript);
            if (named.find()) profile.put("brand", named.group(1) != null ? named.group(1) : named.group(2));
        }
        if (!profile.containsKey("brand")) {
            Matcher described = Pattern.compile("\\b(?:it is|it's|its|which is|that is) (?:a |an )?([A-Z][\\w-]+)((?: (?:[A-Z][\\w-]*|\\d+[\\w-]*))*)")
                    .matcher(transcript);
            if (described.find()) {
                profile.put("brand", described.group(1));
                if (!described.group(2).isBlank() && !profile.containsKey("model")) profile.put("model", described.group(2).strip());
            }
        }
        if (!profile.containsKey("color")) {
            for (String word : text.split(" ")) if (COLORS.contains(word)) { profile.put("color", word); break; }
        }
        if (!profile.containsKey("location")) {
            Matcher room = ROOM.matcher(text);
            if (room.find()) profile.put("location", room.group(1));
        }
        if (!profile.containsKey("purchaseSource")) {
            Matcher store = STORES.matcher(text);
            if (store.find()) profile.put("purchaseSource", capitalize(store.group(1)));
        }
        String numbers = SpokenText.withNumbers(transcript);
        String price = model.path("purchasePrice").asText("").replaceAll("[^0-9.]", "");
        if (price.isEmpty() || !numbers.replace(",", "").contains(price.replaceFirst("\\.0+$", ""))) {
            Matcher amount = Pattern.compile("\\b(?:for|at|price(?: is)?|cost(?:s|ing)?|paid|worth|rs|rupees|inr|usd)(?: of)? (?:rs |rupees |inr |usd |about |around )?(\\d+(?:\\.\\d+)?)( ?k)?\\b"
                    + "|\\b(\\d+(?:\\.\\d+)?)( ?k)? (?:rupees|rs|inr|dollars|usd|bucks)\\b").matcher(numbers);
            price = "";
            while (amount.find()) {
                String digits = amount.group(1) != null ? amount.group(1) : amount.group(3);
                String thousands = amount.group(1) != null ? amount.group(2) : amount.group(4);
                if (digits.matches("(19|20)\\d\\d") && !numbers.matches(".*\\b(?:rupees|rs|price)\\b.*")) continue;
                price = thousands != null ? new java.math.BigDecimal(digits).multiply(java.math.BigDecimal.valueOf(1000)).toPlainString() : digits;
                break;
            }
        }
        if (!price.isEmpty() && price.length() <= 18) profile.put("purchasePrice", price);
        if (numbers.matches(".*\\b(?:rupees|rs|inr)\\b.*")) profile.put("purchaseCurrency", "INR");
        else if (numbers.matches(".*\\b(?:dollars|usd|bucks)\\b.*")) profile.put("purchaseCurrency", "USD");
        if (text.matches(".*\\b(?:bought|buy|purchased|purchase|got|vaang\\w*|vang\\w*)\\b.*")) {
            for (var mention : SpokenDates.find(transcript)) {
                if (mention.kind() != SpokenDates.Kind.DATE) continue;
                mention.resolve(today, null, SpokenDates.Direction.PAST)
                        .filter(date -> !date.isAfter(today))
                        .ifPresent(date -> profile.put("purchasedOn", date.toString()));
                break;
            }
        }
        return profile;
    }

    /** "Add my red Honda Activa scooter" gives brand Honda and model Activa. */
    private static void brandBeforeProduct(String transcript, String productPhrase, Map<String, String> profile) {
        Matcher at = Pattern.compile("(?i)(?<![\\p{L}\\p{N}])" + Pattern.quote(productPhrase) + "(?:s|es)?(?![\\p{L}\\p{N}])")
                .matcher(transcript);
        if (!at.find()) return;
        String[] before = transcript.substring(0, at.start()).replaceAll("[^\\p{L}\\p{N}\\- ]", " ").strip().split("\\s+");
        List<String> words = new ArrayList<>();
        for (int i = before.length - 1; i >= 0 && words.size() < 3; i--) {
            String word = before[i];
            String lower = word.toLowerCase(Locale.ENGLISH);
            if (word.isEmpty() || STOP.contains(lower) || COLORS.contains(lower)) break;
            words.addFirst(word);
        }
        if (words.isEmpty()) return;
        String first = words.getFirst();
        // Speech recognition often lower-cases unfamiliar brands ("havel ceiling fan"); keep a lone word that is not
        // a common descriptor, and present it capitalized for review.
        if (!Character.isUpperCase(first.charAt(0))) {
            if (words.size() > 1 || DESCRIPTORS.contains(first.toLowerCase(Locale.ENGLISH)) || first.length() < 2
                    || first.matches(".*\\d.*")) return;
            first = Character.toUpperCase(first.charAt(0)) + first.substring(1);
            words.set(0, first);
        }
        profile.put("brand", first);
        if (words.size() > 1 && !profile.containsKey("model")) profile.put("model", String.join(" ", words.subList(1, words.size())));
    }

    private static String capitalize(String value) {
        StringBuilder out = new StringBuilder();
        for (String word : value.split(" ")) {
            if (!out.isEmpty()) out.append(' ');
            out.append(Character.toUpperCase(word.charAt(0))).append(word.substring(1));
        }
        return out.toString();
    }
}
