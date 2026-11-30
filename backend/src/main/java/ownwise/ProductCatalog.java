package ownwise;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * The versioned product catalog (catalog/products-v3.json) is the source of truth for known products.
 * Every category, product, part and specification has a stable ID; saved assets reference the product ID.
 */
@Component
class ProductCatalog {
    /** productId is null for a custom product that is not in the catalog. */
    record Match(String productId, String product, String category, boolean recurringService) {}

    final JsonNode contents;
    private final Set<String> specificationLabels = new HashSet<>();
    /** Default picture per product ID; pictures live in a folder per category, e.g. /catalog/vehicles/car.svg. */
    private final Map<String, String> images = new HashMap<>();
    private final String fallbackImage;

    ProductCatalog(ObjectMapper mapper) throws IOException {
        try (var input = new ClassPathResource("catalog/products-v3.json").getInputStream()) {
            contents = mapper.readTree(input);
        }
        fallbackImage = contents.path("fallbackImage").asText();
        for (var category : contents.path("categories")) {
            for (var product : category.path("products")) {
                product.path("specifications").forEach(label -> specificationLabels.add(label.asText().toLowerCase()));
                images.put(product.path("id").asText(), product.path("image").asText(fallbackImage));
            }
        }
    }

    /** The catalog picture for a product ID, or the custom-product picture when the ID is null or unknown. */
    String imageFor(String productId) {
        return productId == null ? fallbackImage : images.getOrDefault(productId, fallbackImage);
    }

    List<Match> matches(String name) {
        List<Match> matches = new ArrayList<>();
        for (var category : contents.path("categories")) {
            for (var product : category.path("products")) {
                String title = product.path("name").asText();
                boolean alias = false;
                for (var candidate : product.path("aliases")) {
                    if (candidate.asText().equalsIgnoreCase(name)) alias = true;
                }
                if (title.equalsIgnoreCase(name) || alias) {
                    matches.add(new Match(product.path("id").asText(), title, category.path("name").asText(),
                            product.path("recurringService").asBoolean()));
                }
            }
        }
        return matches;
    }

    Match resolve(String name, String correction) {
        var matches = matches(name);
        if (matches.size() > 1) {
            throw new ApiFailure(422, "ambiguous_product", "Choose a catalog product: "
                    + String.join(" or ", matches.stream().map(Match::product).toList()) + ".");
        }
        Match match = matches.isEmpty() ? new Match(null, name, "Other / Custom", false) : matches.getFirst();
        return correction == null ? match : new Match(match.productId(), match.product(), correction, match.recurringService());
    }

    /**
     * A specification that the catalog defines for other products but not for this one, such as
     * "Battery capacity" on a washing machine. Custom names that the catalog does not know are allowed.
     */
    String misplacedSpecification(String productId, Iterable<String> names) {
        if (productId == null) return null;
        Set<String> allowed = new HashSet<>();
        for (var category : contents.path("categories")) {
            for (var product : category.path("products")) {
                if (product.path("id").asText().equals(productId)) {
                    product.path("specifications").forEach(label -> allowed.add(label.asText().toLowerCase()));
                }
            }
        }
        for (String name : names) {
            String key = name.strip().toLowerCase();
            if (specificationLabels.contains(key) && !allowed.contains(key)) return name;
        }
        return null;
    }
}
