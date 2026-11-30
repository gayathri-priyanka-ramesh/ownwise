package ownwise;

import com.fasterxml.jackson.databind.JsonNode;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.time.DateTimeException;
import java.time.ZoneId;
import java.time.LocalDate;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;

@RestController
@RequestMapping("/api")
class VoiceApi {
    private static final long MAX_BYTES = 5L * 1024 * 1024;
    private static final Set<String> AUDIO_TYPES = Set.of("audio/webm", "audio/mp4", "audio/ogg");

    private static final Pattern DATED_FOLLOW_UP = Pattern.compile(
            "^(?:save|set|change|update)\\s+(?:it|the (?:warranty(?: expiry)?|expiry|date))\\s+(?:as|to|on)\\s+(.+)$",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern SPOKEN_RECALL = Pattern.compile(
            "^(?:when does|wind is)\\s+(?:the )?warranty of (?:my |the )?(.+?)\\s+(?:expire|experience)[.!?]*$",
            Pattern.CASE_INSENSITIVE);

    record ProfileInput(String text, String question, JsonNode values, List<String> specifications, String timeZone) {}

    @PostMapping("/profile-interpretations")
    JsonNode profile(@RequestBody ProfileInput input, HttpServletRequest request) {
        AssetApi.requireSameOrigin(request);
        if (input.text() == null || input.text().isBlank() || input.text().length() > 800
                || input.question() == null || input.question().length() > 500 || input.values() == null
                || !input.values().isObject() || input.values().toString().length() > 10000
                || input.specifications() == null || input.specifications().size() > 30
                || input.specifications().stream().anyMatch(name -> name == null || name.length() > 120)) {
            throw new ApiFailure(422, "invalid_profile", "Use a short answer or edit the product form.");
        }
        ZoneId zone;
        try { zone = ZoneId.of(input.timeZone()); }
        catch (Exception error) { throw new ApiFailure(422, "invalid_timezone", "Choose a valid time zone."); }
        var mapper = new com.fasterxml.jackson.databind.ObjectMapper();
        var context = mapper.valueToTree(input);
        var result = worker.profile(context);
        var output = mapper.createObjectNode();
        for (String field : List.of("brand", "purchaseSource", "purchasePrice", "purchaseCurrency", "color", "nickname", "model", "location", "specificationConsent")) {
            var value = result.path(field);
            if (value.isTextual() && !value.asText().isBlank() && value.asText().length() <= 160)
                output.put(field, value.asText().strip());
        }
        String date = result.path("purchaseDateExpression").asText("");
        if (!date.isBlank() && date.length() <= 100)
            WarrantyDates.parse(date, LocalDate.now(zone)).ifPresent(value -> output.put("purchasedOn", value.toString()));
        // Recover spoken values the model missed or left in words: "two thousand five hundred rupees", "from Croma".
        var spoken = ProductMentions.profile(input.text(), null, mapper.createObjectNode(), LocalDate.now(zone));
        String modelPrice = output.path("purchasePrice").asText("").replace(",", "");
        if (!modelPrice.matches("\\d+(?:\\.\\d{1,2})?") || !SpokenText.withNumbers(input.text()).contains(modelPrice.replaceFirst("\\.0+$", ""))) {
            output.remove("purchasePrice");
            if (spoken.containsKey("purchasePrice")) output.put("purchasePrice", spoken.get("purchasePrice"));
        }
        for (String field : List.of("purchaseCurrency", "purchaseSource", "purchasedOn", "location", "color")) {
            if (!output.has(field) && spoken.containsKey(field)) output.put(field, spoken.get(field));
        }
        for (String field : List.of("brand", "model", "color", "nickname", "location", "purchaseSource")) {
            if (output.has(field) && !ProductMentions.spoken(input.text(), output.path(field).asText())) output.remove(field);
        }
        // "I purchased the air fryer from Reliance Digital": the store is the purchase source, never the brand.
        String brand = output.path("brand").asText("");
        if (!brand.isBlank() && (brand.equalsIgnoreCase(output.path("purchaseSource").asText(""))
                || Pattern.compile("(?i)\\b(?:from|at|on|via|in)\\s+(?:the\\s+)?" + Pattern.quote(brand) + "(?![\\p{L}\\p{N}])")
                        .matcher(input.text()).find())) {
            output.remove("brand");
            if (!output.has("purchaseSource")) output.put("purchaseSource", brand);
        }
        // A product named in the answer fills an empty product field, or replaces it when the speaker says so.
        var named = ProductMentions.product(catalog, input.text());
        String currentProduct = input.values().path("product").asText("");
        if (named.isPresent() && named.get().matches().size() == 1) {
            var match = named.get().matches().getFirst();
            boolean stated = SpokenText.normalize(input.text()).matches(
                    ".*\\b(?:bought|buy|purchased|purchase|got|add|adding|product is|it is|its a|change|actually|not a)\\b.*");
            if (!match.product().equalsIgnoreCase(currentProduct) && (currentProduct.isBlank() || stated)) {
                output.put("product", match.product());
                output.put("category", match.category());
            }
        }
        // "Change the colour of my Amber scooter to black", "rename the Teal scooter to Blue": the named detail is the
        // only change, so nothing else heard in the sentence (such as the asset's own name) is treated as a new value.
        var change = Pattern.compile("(?i)\\b(?:(rename)|(?:change|set|update|edit|modify|correct|fix|make)\\s+(?:the\\s+|its\\s+|my\\s+)?(?:[\\p{L}'’]+\\s+){0,4}?"
                + "(nickname|name|colou?r|brand|model|location|place|price|purchase source))\\b.*?\\b(?:to|as)\\s+(.{1,80})$")
                .matcher(input.text().strip().replaceAll("[.!]+$", ""));
        if (change.find()) {
            String detail = change.group(1) != null ? "nickname" : change.group(2).toLowerCase(Locale.ENGLISH);
            String field = switch (detail) {
                case "nickname", "name" -> "nickname";
                case "color", "colour" -> "color";
                case "location", "place" -> "location";
                case "price" -> "purchasePrice";
                case "purchase source" -> "purchaseSource";
                default -> detail;
            };
            String value = change.group(3).strip().replaceAll("^[\"“”']+|[\"“”']+$", "");
            if (field.equals("purchasePrice")) value = SpokenText.withNumbers(value).replaceAll("[^0-9.]", "");
            if (!value.isBlank()) {
                for (String other : List.of("brand", "purchaseSource", "purchasePrice", "color", "nickname", "model", "location", "product", "category")) output.remove(other);
                output.put(field, value);
            }
        }
        // "Save it as Priya's phone", "call it Hall fan", or a short reply to the nickname question, gives the nickname.
        if (!output.has("nickname")) {
            String said = input.text().strip().replaceAll("[.!]+$", "");
            boolean askedNickname = input.question().toLowerCase(Locale.ENGLISH).contains("nickname");
            var naming = Pattern.compile("(?i)^(?:please\\s+)?(?:(?:save|call|name|keep|set|make|put)\\s+(?:it|this|that|the nickname|nickname|the name)?\\s*(?:as|to|is)?"
                    + "|(?:the\\s+|its\\s+)?(?:nickname|name)\\s+(?:is|as|will be|should be|can be)|(?:it is|it's|its)\\s+called)\\s+(.{2,80})$").matcher(said);
            boolean cue = SpokenText.normalize(said).matches(".*\\b(?:nickname|call it|name it|save it as|keep it as|called)\\b.*");
            String nickname = null;
            if (naming.matches() && (askedNickname || cue)) nickname = naming.group(1);
            else if (askedNickname && said.split("\\s+").length <= 5 && !said.matches(".*\\d{3,}.*")
                    && VoiceIntent.approval(said) == VoiceIntent.Approval.NONE && !output.fieldNames().hasNext()) nickname = said;
            if (nickname != null) {
                nickname = nickname.strip().replaceAll("^[\"“”']+|[\"“”']+$", "");
                if (nickname.length() >= 2 && nickname.length() <= 80) output.put("nickname", nickname);
            }
        }
        // Consent only answers the specifications question, and specification values must have been spoken.
        // Both "Would you like to add detailed specifications…?" and a specification question ("What is the Storage?")
        // can be answered with consent or a refusal such as "I will add the rest later".
        String asked = input.question().toLowerCase(Locale.ENGLISH);
        boolean askedConsent = asked.contains("specification") || asked.contains("what is the ") || asked.contains("would you also like to add");
        if (!askedConsent) output.remove("specificationConsent");
        String numbered = SpokenText.withNumbers(input.text());
        if (!output.has("specificationConsent") && askedConsent) {
            String reply = SpokenText.normalize(input.text());
            if (VoiceIntent.approval(input.text()) == VoiceIntent.Approval.APPROVE || reply.matches("^(?:yes|sure|ok|okay|yeah)\\b.*"))
                output.put("specificationConsent", "yes");
            else if (VoiceIntent.approval(input.text()) == VoiceIntent.Approval.REJECT
                    || reply.matches(".*\\b(?:no|skip|later|not now|leave it|dont|nothing|no thanks)\\b.*"))
                output.put("specificationConsent", "no");
        }
        var specs = output.putObject("specifications");
        for (String name : input.specifications()) {
            JsonNode value = result.path("specifications").path(name);
            if (value.isMissingNode()) {
                var fields = result.path("specifications").fields();
                while (fields.hasNext()) {
                    var field = fields.next();
                    if (field.getKey().strip().equalsIgnoreCase(name)) value = field.getValue();
                }
            }
            String digits = value.asText("").replaceAll("[^0-9.]", "");
            boolean said = ProductMentions.spoken(input.text(), value.asText("")) || (!digits.isEmpty() && numbered.contains(digits));
            if (value.isTextual() && !value.asText().isBlank() && value.asText().length() <= 240 && said)
                specs.put(name, value.asText().strip());
        }
        return output;
    }

    record Transcript(String text) {}
    record Interpretation(String text, String timeZone, UUID selectedAssetId, UUID pendingRequestId, String previousRequest) {}
    record Fields(String name, String category) {}
    record Draft(String type, String action, String summary, Fields fields, List<Assets.Asset> duplicates, java.util.Map<String, String> productFields) {}
    record Clarification(String type, String question, List<Assets.Asset> candidates) {}
    /** Opens the asset's edit form; the form then reads the spoken change from the same transcript. */
    record EditRequest(String type, UUID assetId, String assetName) {}
    record WarrantyFields(String expiresOn) {}
    record WarrantyDraft(String type, String action, UUID assetId, String assetName, String summary,
                         WarrantyFields fields, long expectedVersion, Assets.Warranty currentWarranty) {}
    record ServiceFields(String completedOn, String nextOn, String description) {}
    record ServiceDraft(String type, String action, UUID assetId, String assetName, String summary,
                        ServiceFields fields, boolean nextUnclear, boolean nextFromInterval) {}
    record ServiceDateInput(JsonNode completedOn, String interval) {}
    record ServiceDatePreview(String nextOn) {}
    record AssetResults(String type, String text, List<Assets.Asset> items) {}
    record Answer(String type, UUID assetId, String text) {}

    private final VoiceWorker worker;
    private final Assets assets;
    private final ProductCatalog catalog;
    private final AssetMentions mentions;

    VoiceApi(VoiceWorker worker, Assets assets, ProductCatalog catalog, AssetMentions mentions) {
        this.worker = worker;
        this.assets = assets;
        this.catalog = catalog;
        this.mentions = mentions;
    }

    @PostMapping(path = "/transcriptions", consumes = "multipart/form-data")
    Transcript transcribe(@RequestParam MultipartFile audio, HttpServletRequest request) throws IOException {
        AssetApi.requireSameOrigin(request);
        if (audio.isEmpty()) throw new ApiFailure(400, "empty_audio", "Record a short clip before submitting.");
        if (audio.getSize() > MAX_BYTES) throw tooLarge();
        String contentType = audio.getContentType();
        String type = contentType == null ? "" : contentType.split(";", 2)[0].strip().toLowerCase(Locale.ROOT);
        if (!AUDIO_TYPES.contains(type)) {
            throw new ApiFailure(415, "unsupported_audio", "This recording format is unsupported. Use manual entry.");
        }
        JsonNode result = worker.transcribe(audio.getBytes(), type);
        String text = result.path("text").asText("").strip();
        if (text.isEmpty() || text.length() > 800) {
            throw new ApiFailure(422, "unclear_audio", "Try a short asset name or add manually.");
        }
        return new Transcript(text);
    }

    @PostMapping(path = "/interpretations", consumes = "application/json")
    Object interpret(@RequestBody Interpretation input, HttpServletRequest request) {
        AssetApi.requireSameOrigin(request);
        validate(input);
        String transcript = input.text().strip();
        if (input.previousRequest() != null && input.previousRequest().length() > 800)
            throw new ApiFailure(422, "invalid_context", "Use a shorter previous request.");
        if (input.pendingRequestId() != null) {
            switch (VoiceIntent.approval(transcript)) {
                case APPROVE -> { return java.util.Map.of("type", "confirmation", "requestId", input.pendingRequestId()); }
                case REJECT -> { return clarify("Okay, I haven’t saved it. Say what to change, or choose Cancel."); }
                default -> { }
            }
        }
        var result = worker.interpret(transcript, input.pendingRequestId() != null, input.previousRequest());
        if ("confirm".equals(result.path("action").asText()) && input.pendingRequestId() != null
                && VoiceIntent.approval(transcript) != VoiceIntent.Approval.REJECT
                && SpokenDates.find(transcript).isEmpty()) {
            for (String field : List.of("model", "brand", "color", "purchaseSource", "purchasePrice",
                    "purchaseCurrency", "nickname", "location", "dateExpression", "nextExpression", "purchaseDateExpression")) {
                if (!result.path(field).asText("").isBlank())
                    return clarify("That answer includes changes. Review those changes before confirming.");
            }
            return input.pendingRequestId() == null ? clarify("There is no draft to confirm.")
                    : java.util.Map.of("type", "confirmation", "requestId", input.pendingRequestId());
        }
        var followUp = DATED_FOLLOW_UP.matcher(transcript);
        if (followUp.matches()) {
            if (input.selectedAssetId() == null) return clarify("Which asset’s warranty should I update? Say its name first.");
            return warrantyDraft(assets.find(input.selectedAssetId()), input, followUp.group(1));
        }
        var recall = SPOKEN_RECALL.matcher(transcript);
        String proposed = recall.matches() ? "query_warranty" : result.path("action").asText();
        boolean dated = !SpokenDates.find(transcript).isEmpty();
        String action = recall.matches() ? proposed : VoiceIntent.action(transcript, proposed, dated);
        String previous = input.previousRequest() == null ? "" : input.previousRequest().strip();
        if ("clarify".equals(action) && !previous.isEmpty()) {
            // A spoken choice such as "the Amber one" answers the previous request's "Which asset?" question.
            var chosen = mentions.resolve(transcript, null, "");
            String earlier = VoiceIntent.action(previous, "clarify", !SpokenDates.find(previous).isEmpty());
            if (chosen.asset() == null) {
                // "The first one" / "number one", or a near-miss of a listed name ("Ember" for "Amber").
                var offered = mentions.resolve(previous, null, "").candidates();
                chosen = new AssetMentions.Resolution(mentions.choose(transcript, offered), List.of());
            }
            if (chosen.asset() != null && "edit_asset".equals(earlier)) {
                return editRequest(new Interpretation(previous, input.timeZone(), chosen.asset().id(), input.pendingRequestId(), ""));
            }
            if (chosen.asset() != null && Set.of("set_warranty", "query_warranty", "record_service", "query_service").contains(earlier)) {
                var replay = new Interpretation(previous, input.timeZone(), chosen.asset().id(), input.pendingRequestId(), "");
                return assetOutcome(earlier, "", "", result, replay);
            }
        }
        if ("clarify".equals(action) && previous.isEmpty() && VoiceIntent.productStatement(transcript)
                && ProductMentions.product(catalog, transcript).isPresent()) {
            // A statement that only names a product (often a garbled "I bought a …") opens a reviewable draft.
            action = "add_asset";
        }
        return switch (action) {
            case "add_asset" -> assetDraft(result, input);
            case "find_assets" -> findAssets(transcript, result.path("assetReference").asText(""));
            case "edit_asset" -> editRequest(input);
            case "delete_asset" -> manageGuidance(action, transcript, input);
            case "set_warranty", "query_warranty", "record_service", "query_service" -> assetOutcome(
                    action, result.path("assetReference").asText(""), result.path("dateExpression").asText(""), result, input);
            default -> clarify("I can add an asset, find assets, or record and look up warranties and services. What would you like to do?");
        };
    }

    private static final List<String> APPLIANCES = List.of("Large kitchen appliances", "Small kitchen appliances",
            "Laundry & cleaning", "Cooling, heating & air", "Water & plumbing");
    private static final List<String> ELECTRONICS = List.of("Mobile & wearables", "Computing & networking", "TV & entertainment");
    private static final Map<String, List<String>> CATEGORY_WORDS = Map.ofEntries(
            Map.entry("vehicle", List.of("Vehicles")), Map.entry("two wheeler", List.of("Vehicles")),
            Map.entry("electronic", ELECTRONICS), Map.entry("electronics", ELECTRONICS), Map.entry("gadget", ELECTRONICS),
            Map.entry("computer", List.of("Computing & networking")), Map.entry("wearable", List.of("Mobile & wearables")),
            Map.entry("kitchen appliance", List.of("Large kitchen appliances", "Small kitchen appliances")),
            Map.entry("appliance", APPLIANCES), Map.entry("furniture", List.of("Furniture & fixtures")),
            Map.entry("tool", List.of("Tools, garden & fitness")), Map.entry("fitness", List.of("Tools, garden & fitness")),
            Map.entry("cooling", List.of("Cooling, heating & air")), Map.entry("heating", List.of("Cooling, heating & air")),
            Map.entry("laundry", List.of("Laundry & cleaning")), Map.entry("cleaning", List.of("Laundry & cleaning")),
            Map.entry("power", List.of("Power & backup")), Map.entry("backup", List.of("Power & backup")),
            Map.entry("plumbing", List.of("Water & plumbing")), Map.entry("security", List.of("Security & smart home")),
            Map.entry("entertainment", List.of("TV & entertainment")));
    private static final Pattern ROOMS = Pattern.compile(
            "\\b(master bedroom|guest room|living room|dining room|kids room|pooja room|store room|bedroom|kitchen|bathroom|hall|garage|balcony|study|office|terrace|garden|utility)\\b");

    private Object findAssets(String transcript, String term) {
        String text = SpokenText.normalize(transcript);
        List<Assets.Asset> all = assets.search("");
        java.util.Set<UUID> byLocation = new java.util.LinkedHashSet<>();
        var room = ROOMS.matcher(text);
        String place = room.find() ? room.group(1) : null;
        if (place != null) {
            for (var asset : all) {
                if (asset.location() != null && SpokenText.contains(SpokenText.normalize(asset.location()), place)) byLocation.add(asset.id());
                if (place.equals("kitchen") && asset.category() != null && asset.category().endsWith("kitchen appliances")) byLocation.add(asset.id());
            }
        }
        java.util.Set<String> categories = new java.util.LinkedHashSet<>();
        for (var entry : CATEGORY_WORDS.entrySet()) if (SpokenText.contains(text, entry.getKey())) categories.addAll(entry.getValue());
        for (var category : catalog.contents.path("categories")) {
            if (SpokenText.contains(text, category.path("name").asText())) categories.add(category.path("name").asText());
        }
        java.util.Set<UUID> byCategory = new java.util.LinkedHashSet<>();
        for (var asset : all) if (categories.contains(asset.category())) byCategory.add(asset.id());
        java.util.Set<UUID> byIdentity = new java.util.LinkedHashSet<>();
        mentions.byProduct(transcript).forEach(asset -> byIdentity.add(asset.id()));
        for (var asset : all) if (mentions.score(asset, text) >= 4) byIdentity.add(asset.id());

        java.util.Set<UUID> chosen = new java.util.LinkedHashSet<>();
        if (!byLocation.isEmpty() && !byCategory.isEmpty()) {
            chosen.addAll(byLocation);
            chosen.retainAll(byCategory);
            if (chosen.isEmpty()) chosen.addAll(byLocation);
        } else if (!byLocation.isEmpty()) chosen.addAll(byLocation);
        else if (place != null) {
            return new AssetResults("asset_results", "No assets are saved in the " + place + ".", List.of());
        } else if (!byCategory.isEmpty() || !categories.isEmpty()) {
            chosen.addAll(byCategory);
            chosen.addAll(byIdentity);
        } else if (!byIdentity.isEmpty()) chosen.addAll(byIdentity);
        else if (text.matches(".*\\b(?:everything|all (?:my |of my |the )?(?:things|assets|items|stuff|products)|all assets)\\b.*")) {
            all.forEach(asset -> chosen.add(asset.id()));
        } else {
            String query = term.strip().replaceFirst("(?i)^(my|the|all)\\s+", "");
            if (query.isEmpty() || query.length() > 160 || query.codePoints().anyMatch(Character::isISOControl)
                    || !SpokenText.contains(text, query)) {
                return clarify("Which product, category or room should I look up?");
            }
            assets.search(query).forEach(asset -> chosen.add(asset.id()));
        }
        List<Assets.Asset> found = all.stream().filter(asset -> chosen.contains(asset.id())).toList();
        List<Assets.Asset> spoken = found.stream().limit(5).toList();
        String answer = found.isEmpty() ? "No saved assets match that." : "I found "
                + String.join(", ", spoken.stream().map(mentions::spokenName).toList()) + "."
                + (found.size() > spoken.size() ? " More matches are on screen." : "");
        return new AssetResults("asset_results", answer, found);
    }

    /** Editing by voice opens the asset's form, like adding one: the change is filled in and saved on "save". */
    private Object editRequest(Interpretation input) {
        var resolved = mentions.resolve(input.text(), input.selectedAssetId(), "");
        if (!resolved.candidates().isEmpty()) {
            return new Clarification("clarification", "Which asset do you want to edit?", resolved.candidates());
        }
        if (resolved.asset() == null) return clarify("Which asset do you want to edit? Say its name or open it first.");
        return new EditRequest("edit", resolved.asset().id(), mentions.spokenName(resolved.asset()));
    }

    /** Deleting by voice is not supported; point to the reviewed on-screen control instead. */
    private Object manageGuidance(String action, String transcript, Interpretation input) {
        boolean delete = "delete_asset".equals(action);
        String control = delete ? "Delete asset" : "Edit asset";
        String verb = delete ? "delete" : "edit";
        var resolved = mentions.resolve(transcript, null, "");
        if (resolved.asset() != null) {
            return new AssetResults("asset_results", "I can’t " + verb + " assets by voice. Open "
                    + mentions.spokenName(resolved.asset()) + " and choose " + control + "."
                    + (delete ? " You can restore it from Deleted assets for " + DeletedAssetPurge.DEFAULT_DAYS + " days." : ""), List.of(resolved.asset()));
        }
        if (!resolved.candidates().isEmpty()) {
            return new AssetResults("asset_results", "I can’t " + verb + " assets by voice. Open the one you mean and choose "
                    + control + ".", resolved.candidates());
        }
        return clarify("I can’t " + verb + " assets by voice. Open the asset and choose " + control + ".");
    }

    private Object assetDraft(JsonNode result, Interpretation input) {
        String transcript = input.text();
        LocalDate today = LocalDate.now(ZoneId.of(input.timeZone()));
        var spokenProduct = ProductMentions.product(catalog, transcript);
        String product;
        List<ProductCatalog.Match> matches;
        if (spokenProduct.isPresent()) {
            product = spokenProduct.get().phrase();
            matches = spokenProduct.get().matches();
        } else {
            // A custom product must have been spoken; never invent one from an unclear request.
            String proposed = result.path("product").asText("").strip();
            if (!ProductMentions.spoken(transcript, proposed)) proposed = result.path("name").asText("").strip();
            proposed = proposed.replaceFirst("(?i)^(?:my|a|an|the|new|our)\\s+", "").replaceFirst("(?i)^new\\s+", "");
            if (proposed.isBlank() || proposed.length() > 120 || !ProductMentions.spoken(transcript, proposed)
                    || proposed.split("\\s+").length > 5) {
                return clarify("Which product should I add? For example, say “Add my Samsung refrigerator”.");
            }
            product = proposed;
            matches = catalog.matches(proposed);
        }
        var profile = new java.util.LinkedHashMap<String, String>();
        profile.put("product", matches.size() == 1 ? matches.getFirst().product() : product);
        profile.putAll(ProductMentions.profile(transcript, product, result, today));
        String category = matches.size() == 1 ? matches.getFirst().category() : null;
        if (category == null && spokenProduct.isEmpty()) {
            String proposedCategory = result.path("category").asText("").strip();
            for (var group : catalog.contents.path("categories")) {
                if (group.path("name").asText().equalsIgnoreCase(proposedCategory)) category = group.path("name").asText();
            }
            if (category == null) category = "Other / Custom";
        }
        if (category != null) profile.put("category", category);
        String label = String.join(" ", java.util.stream.Stream.of(profile.get("brand"), profile.get("model"))
                .filter(java.util.Objects::nonNull).toList());
        String productLabel = profile.get("product");
        String name = label.isEmpty() ? productLabel
                : SpokenText.normalize(label).contains(SpokenText.normalize(productLabel)) ? label
                : label + " " + productLabel.toLowerCase(Locale.ENGLISH);
        return new Draft("draft", "add_asset", "Add " + name, new Fields(name, category),
                assets.likelyDuplicates(productLabel).stream().filter(asset -> !asset.deleted()).toList(), profile);
    }

    private Object assetOutcome(String action, String reference, String expression, JsonNode result, Interpretation input) {
        reference = reference.strip();
        if (reference.length() > 160 || reference.codePoints().anyMatch(Character::isISOControl)) reference = "";
        var resolved = mentions.resolve(input.text(), input.selectedAssetId(), reference);
        if (!resolved.candidates().isEmpty()) {
            return new Clarification("clarification", "Which asset do you mean?", resolved.candidates());
        }
        if (resolved.asset() == null) {
            return clarify(reference.isEmpty() || reference.matches("(?i)it|its|this|that|this asset")
                    ? "Which asset do you mean? Say its name or open it first."
                    : "No saved asset matches that name. Edit the transcript or search for the asset.");
        }
        Assets.Asset asset = resolved.asset();

        if ("query_warranty".equals(action)) {
            Assets.Warranty current = assets.warranty(asset.id());
            String answer = current == null
                    ? "No warranty expiry is saved for " + mentions.spokenName(asset) + "."
                    : "The saved warranty expiry for " + mentions.spokenName(asset) + " is "
                            + current.expiresOn().format(WarrantyDates.DISPLAY) + ".";
            return new Answer("answer", asset.id(), answer);
        }

        return switch (action) {
            case "record_service" -> serviceDraft(asset, input, expression,
                    result.path("nextExpression").asText(""), result.path("description").asText(""));
            case "query_service" -> serviceAnswer(asset,
                    VoiceIntent.serviceQuestion(input.text(), result.path("serviceQuestion").asText("")));
            default -> warrantyDraft(asset, input, expression);
        };
    }

    @PostMapping(path = "/service-date-preview", consumes = "application/json")
    ServiceDatePreview serviceDatePreview(@RequestBody ServiceDateInput input, HttpServletRequest request) {
        AssetApi.requireSameOrigin(request);
        LocalDate completed = Assets.dateField(input.completedOn(), "Completed date", true);
        String interval = input.interval();
        if (interval == null || interval.isBlank() || interval.length() > 100) {
            throw new ApiFailure(422, "invalid_interval", "Enter an interval such as six months.");
        }
        return new ServiceDatePreview(ServiceDates.next(interval, completed, completed)
                .orElseThrow(() -> new ApiFailure(422, "invalid_interval",
                        "Enter a valid next date or an interval such as six months.")).toString());
    }

    private ServiceDraft serviceDraft(Assets.Asset asset, Interpretation input,
                                      String completedExpression, String nextExpression, String description) {
        var today = LocalDate.now(ZoneId.of(input.timeZone()));
        String text = input.text();
        var mentions = SpokenDates.find(text);
        java.util.Optional<LocalDate> completed;
        java.util.Optional<LocalDate> next;
        boolean mentionedNext;
        boolean interval;
        boolean future = false;
        if (!mentions.isEmpty()) {
            // Dates after "next", "due" or "again", and intervals after the completed date, describe the next service.
            String numbered = SpokenDates.numberText(text);
            SpokenDates.Mention done = null, upcoming = null;
            int previous = 0;
            for (var mention : mentions) {
                String before = numbered.substring(previous, mention.start());
                boolean cue = before.matches("(?s).*\\b(?:next|due|again|following|upcoming|then|after that|repeat)\\b.*")
                        || mention.text().matches("^(?:every|after)\\b.*");
                if (upcoming == null && (cue || (mention.kind() == SpokenDates.Kind.INTERVAL && done != null))) upcoming = mention;
                else if (done == null && mention.kind() == SpokenDates.Kind.DATE) done = mention;
                previous = mention.end();
            }
            completed = done == null ? java.util.Optional.empty() : done.resolve(today, null, SpokenDates.Direction.PAST);
            future = completed.filter(date -> date.isAfter(today)).isPresent();
            if (future) completed = java.util.Optional.empty();
            final var nextMention = upcoming;
            next = nextMention == null ? java.util.Optional.empty() : completed.flatMap(date ->
                    nextMention.resolve(today, date, SpokenDates.Direction.FUTURE).filter(value -> !value.isBefore(date)));
            mentionedNext = upcoming != null || text.matches("(?is).*\\bnext (?:service|maintenance)\\b.*");
            interval = upcoming != null && upcoming.kind() == SpokenDates.Kind.INTERVAL;
        } else {
            completed = completedExpression.length() <= 100 && ServiceDates.stated(text, completedExpression)
                    ? WarrantyDates.parse(completedExpression, today) : java.util.Optional.<LocalDate>empty();
            mentionedNext = !nextExpression.isBlank() || text.matches("(?is).*\\bnext (?:service|maintenance)\\b.*");
            next = completed.filter(date -> nextExpression.length() <= 100 && ServiceDates.stated(text, nextExpression))
                    .flatMap(date -> ServiceDates.next(nextExpression, date, today));
            interval = next.isPresent() && ServiceDates.isInterval(nextExpression);
        }
        boolean nextUnclear = mentionedNext && next.isEmpty() && completed.isPresent();
        String notes = description.length() <= 500 && !description.isBlank()
                && text.toLowerCase(Locale.ENGLISH).contains(description.toLowerCase(Locale.ENGLISH)) ? description : workDone(text);
        String name = this.mentions.spokenName(asset);
        String summary = future ? "The completed date can’t be in the future. When was the service done?"
                : completed.isEmpty() ? "When was the service for " + name + " completed?"
                : nextUnclear ? "What date is the next service due? You can also leave it blank."
                : "Review the completed service for " + name + ".";
        return new ServiceDraft("draft", "record_service", asset.id(), name, summary,
                new ServiceFields(completed.map(Object::toString).orElse(""),
                        next.map(Object::toString).orElse(""), notes), nextUnclear, interval && next.isPresent());
    }

    /** A spoken clause describing the work, such as "they cleaned the drum". */
    private static String workDone(String transcript) {
        for (String clause : transcript.split("[,;.]|\\band\\b")) {
            String part = clause.strip();
            String lower = part.toLowerCase(Locale.ENGLISH);
            if (part.length() < 6 || part.length() > 160 || !SpokenDates.find(part).isEmpty()) continue;
            if (lower.matches(".*\\b(?:replaced|cleaned|changed|fixed|checked|repaired|tightened|refilled|topped up|adjusted|oiled|installed|washed|filter|oil|brake|chain|battery|compressor|gas)\\b.*")
                    && !lower.matches(".*\\b(?:serviced|servicing|service done|service was)\\b.*")) {
                return part.replaceFirst("(?i)^(?:they|the technician|technician|the mechanic|mechanic|he|she)\\s+", "");
            }
        }
        return "";
    }

    private Answer serviceAnswer(Assets.Asset asset, String question) {
        Assets.ServiceEvent latest = assets.latestService(asset.id());
        String name = mentions.spokenName(asset);
        String last = latest == null ? "No completed service is saved for " + name + "."
                : "The last service for " + name + " was on "
                        + latest.completedOn().format(WarrantyDates.DISPLAY) + ".";
        String next = latest == null || latest.nextOn() == null
                ? "No next service date is saved for " + name + "."
                : "The next service for " + name + " is due on "
                        + latest.nextOn().format(WarrantyDates.DISPLAY) + ".";
        return new Answer("answer", asset.id(), switch (question) {
            case "last" -> last;
            case "next" -> next;
            default -> last + " " + next;
        });

    }

    private WarrantyDraft warrantyDraft(Assets.Asset asset, Interpretation input, String expression) {
        Assets.Warranty current = assets.warranty(asset.id());
        var today = LocalDate.now(ZoneId.of(input.timeZone()));
        var found = SpokenDates.find(input.text());
        java.util.Optional<LocalDate> expiry;
        boolean ambiguous = false;
        if (!found.isEmpty()) {
            // "Extended by one year" counts from the saved expiry; other intervals count from today.
            LocalDate anchor = current != null && input.text().toLowerCase(Locale.ENGLISH).matches("(?s).*\\bextend\\w*\\b.*")
                    ? current.expiresOn() : today;
            var values = found.stream().map(m -> m.resolve(today, anchor, SpokenDates.Direction.FUTURE))
                    .flatMap(java.util.Optional::stream).distinct().toList();
            ambiguous = values.size() > 1;
            expiry = values.size() == 1 ? java.util.Optional.of(values.getFirst()) : java.util.Optional.empty();
        } else {
            expiry = WarrantyDates.resolve(input.text(), expression, ZoneId.of(input.timeZone()));
        }
        String name = mentions.spokenName(asset);
        return new WarrantyDraft("draft", "set_warranty", asset.id(), name,
                expiry.isPresent() ? "Review the warranty expiry for " + name
                        : ambiguous ? "I heard more than one date. Pick the expiry below or say just one date."
                        : "What date should I use for the warranty of " + name + "? Pick it below or say the date.",
                new WarrantyFields(expiry.map(Object::toString).orElse("")),
                current == null ? 0 : current.version(), current);
    }

    private static void validate(Interpretation input) {
        if (input.text() == null || input.text().isBlank() || input.text().length() > 800
                || input.timeZone() == null || input.timeZone().length() > 80) {
            throw new ApiFailure(422, "invalid_transcript", "Enter a short asset request and try again.");
        }
        try {
            ZoneId.of(input.timeZone());
        } catch (DateTimeException error) {
            throw new ApiFailure(422, "invalid_timezone", "Select a valid time zone and try again.");
        }
    }

    private static Clarification clarify(String question) {
        return new Clarification("clarification", question, List.of());
    }

    private static ApiFailure tooLarge() {
        return new ApiFailure(413, "audio_too_large", "Keep the recording under 5 MiB.");
    }
}
