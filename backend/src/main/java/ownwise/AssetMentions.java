package ownwise;

import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/**
 * Resolves which saved asset a transcript refers to using only words that were spoken:
 * nickname, original label, brand, model and catalog product names or aliases.
 * A model-suggested reference is used only when it also appears in the transcript.
 */
@Component
class AssetMentions {
    record Resolution(Assets.Asset asset, List<Assets.Asset> candidates) {
        static Resolution none() { return new Resolution(null, List.of()); }
    }

    private static final Set<String> STOP = Set.of("my", "the", "a", "an", "our", "new", "old", "of", "and", "for");
    private static final Set<String> COLORS = Set.of("red", "blue", "green", "black", "white", "silver", "grey", "gray",
            "yellow", "orange", "pink", "purple", "brown", "gold", "golden", "maroon", "beige", "teal", "indigo");

    private final Assets assets;
    private final ProductCatalog catalog;

    AssetMentions(Assets assets, ProductCatalog catalog) {
        this.assets = assets;
        this.catalog = catalog;
    }

    Resolution resolve(String transcript, UUID selectedId, String modelReference) {
        String text = SpokenText.normalize(transcript);
        List<Assets.Asset> active = assets.search("");
        int best = 0;
        List<Assets.Asset> top = new ArrayList<>();
        for (var asset : active) {
            int score = score(asset, text);
            if (score > best) { best = score; top = new ArrayList<>(List.of(asset)); }
            else if (score == best && score > 0) top.add(asset);
        }
        if (best >= 4) {
            if (top.size() == 1) return new Resolution(top.getFirst(), List.of());
            for (var asset : top) if (asset.id().equals(selectedId)) return new Resolution(asset, List.of());
            return new Resolution(null, top);
        }
        if (selectedId != null) {
            try { return new Resolution(assets.find(selectedId), List.of()); }
            catch (ApiFailure missing) { /* the selected asset was deleted */ }
        }
        String reference = modelReference == null ? "" : modelReference.strip().replaceFirst("(?i)^(my|the)\\s+", "");
        if (!reference.isEmpty() && !reference.matches("(?i)it|its|this|that|this asset") && SpokenText.contains(text, reference)) {
            var matches = assets.search(reference);
            if (matches.size() == 1) return new Resolution(matches.getFirst(), List.of());
            if (matches.size() > 1) return new Resolution(null, matches);
        }
        return Resolution.none();
    }

    private static final List<String> ORDINALS = List.of("first", "second", "third", "fourth", "fifth");

    /** Picks one of the offered choices by position or by a near-miss of its nickname, brand or label. */
    Assets.Asset choose(String transcript, List<Assets.Asset> offered) {
        if (offered.isEmpty()) return null;
        String text = SpokenText.withNumbers(transcript);
        for (int i = 0; i < offered.size() && i < ORDINALS.size(); i++) {
            if (text.matches(".*\\b(?:" + ORDINALS.get(i) + "|number " + (i + 1) + "|option " + (i + 1) + ")\\b.*")
                    || text.matches("^(?:the )?" + (i + 1) + "(?: one)?$")) return offered.get(i);
        }
        Assets.Asset match = null;
        for (var asset : offered) {
            for (String name : java.util.stream.Stream.of(asset.nickname(), asset.brand(), asset.model(), asset.name())
                    .filter(AssetMentions::present).toList()) {
                for (String spoken : text.split(" ")) {
                    for (String word : SpokenText.normalize(name).split(" ")) {
                        if (word.length() >= 4 && distance(spoken, word) <= 1) {
                            if (match != null && match != asset) return null;
                            match = asset;
                        }
                    }
                }
            }
        }
        return match;
    }

    private static int distance(String a, String b) {
        int[] row = new int[b.length() + 1];
        for (int j = 0; j <= b.length(); j++) row[j] = j;
        for (int i = 1; i <= a.length(); i++) {
            int previous = row[0];
            row[0] = i;
            for (int j = 1; j <= b.length(); j++) {
                int current = row[j];
                row[j] = Math.min(Math.min(row[j] + 1, row[j - 1] + 1), previous + (a.charAt(i - 1) == b.charAt(j - 1) ? 0 : 1));
                previous = current;
            }
        }
        return row[b.length()];
    }

    /** A natural name for speech: "Amber scooter", "Samsung refrigerator" or the original label. */
    String spokenName(Assets.Asset asset) {
        String product = asset.product() == null || asset.product().isBlank() ? asset.name() : asset.product();
        Set<String> phrases = productPhrases(asset);
        if (present(asset.nickname())) {
            String nick = SpokenText.normalize(asset.nickname());
            boolean named = phrases.stream().anyMatch(p -> SpokenText.contains(nick, p));
            return named ? asset.nickname() : asset.nickname() + " " + product.toLowerCase(java.util.Locale.ENGLISH);
        }
        String lead = String.join(" ", java.util.stream.Stream.of(asset.brand(), asset.model())
                .filter(AssetMentions::present).toList());
        if (lead.isEmpty()) return asset.name();
        String normalizedLead = SpokenText.normalize(lead);
        if (SpokenText.contains(normalizedLead, product) || phrases.stream().anyMatch(p -> SpokenText.contains(normalizedLead, p))) return lead;
        return lead + " " + product.toLowerCase(java.util.Locale.ENGLISH);
    }

    /** Assets whose catalog product is named in the transcript, e.g. "scooters" or "my cycle". */
    List<Assets.Asset> byProduct(String transcript) {
        String text = SpokenText.normalize(transcript);
        List<Assets.Asset> found = new ArrayList<>();
        for (var asset : assets.search("")) {
            for (String phrase : productPhrases(asset)) {
                if (SpokenText.contains(text, phrase)) { found.add(asset); break; }
            }
        }
        return found;
    }

    int score(Assets.Asset asset, String text) {
        int score = 0;
        if (present(asset.nickname()) && SpokenText.contains(text, asset.nickname())) score += 10;
        Set<String> products = productPhrases(asset);
        String label = asset.name() == null ? "" : asset.name();
        if (!label.isBlank() && !products.contains(SpokenText.normalize(label)) && SpokenText.contains(text, label)) score += 10;
        else {
            // Distinctive words of a legacy label such as "Indigo" in "Indigo bicycle".
            Set<String> productWords = new LinkedHashSet<>();
            products.forEach(p -> productWords.addAll(List.of(p.split(" "))));
            for (String word : SpokenText.normalize(label).split(" ")) {
                if (word.length() > 2 && !STOP.contains(word) && !productWords.contains(word) && !COLORS.contains(word)
                        && SpokenText.contains(text, word)) { score += 6; break; }
            }
        }
        if (present(asset.brand()) && SpokenText.contains(text, asset.brand())) score += 4;
        if (present(asset.model()) && asset.model().matches(".*\\p{L}.*") && SpokenText.contains(text, asset.model())) score += 4;
        for (String phrase : products) {
            if (SpokenText.contains(text, phrase)) { score += 5; break; }
        }
        if (score > 0 && present(asset.color()) && SpokenText.contains(text, asset.color())) score += 1;
        if (score > 0 && present(asset.location()) && SpokenText.contains(text, asset.location())) score += 1;
        return score;
    }

    /** Catalog product names and aliases that describe the asset's product or label. */
    Set<String> productPhrases(Assets.Asset asset) {
        String identity = SpokenText.normalize((asset.product() == null ? "" : asset.product()) + " " + (asset.name() == null ? "" : asset.name()));
        Set<String> phrases = new LinkedHashSet<>();
        for (var category : catalog.contents.path("categories")) {
            for (var product : category.path("products")) {
                List<String> names = new ArrayList<>();
                names.add(product.path("name").asText());
                product.path("aliases").forEach(alias -> names.add(alias.asText()));
                boolean described = names.stream().anyMatch(name -> SpokenText.contains(identity, name));
                if (described) names.forEach(name -> phrases.add(SpokenText.normalize(name)));
            }
        }
        if (phrases.isEmpty() && asset.product() != null) phrases.add(SpokenText.normalize(asset.product()));
        return phrases;
    }

    private static boolean present(String value) {
        return value != null && SpokenText.normalize(value).length() >= 2;
    }
}
