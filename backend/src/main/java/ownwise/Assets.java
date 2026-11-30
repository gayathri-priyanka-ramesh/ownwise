package ownwise;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.HexFormat;
import java.util.List;
import java.util.UUID;

@Service
class Assets {
    /**
     * hasImage says whether the user saved a photo; defaultImage is the catalog picture for the product.
     * Clients show the photo, and fall back to defaultImage when there is none or it fails to load.
     */
    record Asset(UUID id, String name, String category, String product, String nickname, String brand,
                 String model, String color, String location, String displayName, long version, boolean deleted, boolean hasImage,
                 String catalogProductId, String defaultImage, java.math.BigDecimal purchasePrice, String purchaseCurrency) {
        Asset withDefaultImage(String image) {
            return new Asset(id, name, category, product, nickname, brand, model, color, location, displayName,
                    version, deleted, hasImage, catalogProductId, image, purchasePrice, purchaseCurrency);
        }
    }
    record LibrarySaved(UUID assetId, UUID entityId, String message) {}
    private static final String ASSET_COLUMNS = """
            SELECT id, name, category, product, nickname, brand, model, color, location,
              CASE WHEN brand IS NULL AND model IS NULL AND color IS NULL AND location IS NULL AND serial_number IS NULL
                THEN COALESCE(nickname, name)
                ELSE concat_ws(' · ', COALESCE(NULLIF(concat_ws(' ', brand, model), ''), nickname, name),
                  color, nickname, COALESCE(location, serial_number)) END AS display_name,
              version, deleted_at IS NOT NULL AS deleted, EXISTS (SELECT 1 FROM asset_image ai WHERE ai.asset_id = asset.id) AS has_image,
              catalog_product_id, NULL::text AS default_image, purchase_price, purchase_currency FROM asset
            """;
    record Confirmation(UUID requestId, String action, UUID assetId, JsonNode fields, Long expectedVersion) {}
    record Saved(UUID assetId, String message) {}
    record ServiceEvent(UUID id, LocalDate completedOn, LocalDate nextOn, String description) {}
    record ServiceSaved(UUID assetId, UUID serviceId, String message) {}
    record Warranty(LocalDate expiresOn, long version, String provider, String terms) {}
    static class StaleWarranty extends ApiFailure {
        final Warranty current;

        StaleWarranty(Warranty current) {
            super(409, "stale_warranty", "The saved warranty changed. Review the latest expiry before confirming.");
            this.current = current;
        }
    }

    record Receipt(String payloadHash, JsonNode result) {}

    private final JdbcClient db;
    private final ObjectMapper json;

    private final AssetLibrary library;
    private final ProductCatalog catalog;

    Assets(JdbcClient db, ObjectMapper json, AssetLibrary library, ProductCatalog catalog) {
        this.db = db;
        this.json = json;
        this.library = library;
        this.catalog = catalog;
    }

    List<Asset> search(String query) {
        return search(query, false);
    }

    List<Asset> search(String query, boolean deleted) {
        String term = query.strip();
        var aliases = catalog.matches(term);
        String alternate = aliases.size() == 1 ? aliases.getFirst().product() : term;
        return db.sql(ASSET_COLUMNS + """
                WHERE (deleted_at IS NOT NULL) = :deleted AND (
                  strpos(lower(concat_ws(' ', name, product, nickname, brand, model, color, location,
                    category, legacy_label)), lower(:query)) > 0
                  OR lower(product) = lower(:alternate) OR :query = ''
                  OR NOT EXISTS (SELECT 1 FROM unnest(regexp_split_to_array(lower(:query), '[[:space:]]+')) AS token
                    WHERE strpos(lower(concat_ws(' ', name, product, nickname, brand, model, color, location,
                      category, legacy_label)), token) = 0))
                ORDER BY lower(name), id
                """).param("query", term).param("alternate", alternate).param("deleted", deleted).query(Asset.class).list()
                .stream().map(this::withPicture).toList();
    }

    private Asset withPicture(Asset asset) {
        return asset.withDefaultImage(catalog.imageFor(asset.catalogProductId()));
    }

    List<Asset> likelyDuplicates(String name) {
        return search(name).stream().limit(5).toList();
    }

    Asset find(UUID id) {
        return find(id, false);
    }

    Asset find(UUID id, boolean includeDeleted) {
        return db.sql(ASSET_COLUMNS + " WHERE id = :id AND (:includeDeleted OR deleted_at IS NULL)")
                .param("id", id).param("includeDeleted", includeDeleted).query(Asset.class).optional().map(this::withPicture)
                .orElseThrow(() -> new ApiFailure(404, "asset_not_found", "This asset could not be found."));
    }

    boolean storageReady() {
        db.sql("SELECT id FROM asset LIMIT 0").query(UUID.class).list();
        return true;
    }

    @Transactional
    public JsonNode confirm(Confirmation request) {
        if (request.requestId() == null || request.action() == null || request.fields() == null
                || !request.fields().isObject()) {
            throw new ApiFailure(400, "invalid_request", "Send a request ID, action and reviewed fields.");
        }
        return switch (request.action()) {
            case "add_asset" -> request.fields().has("product") ? confirmLibrary(request) : confirmAsset(request);
            case "set_warranty" -> confirmWarranty(request);
            case "record_service" -> confirmService(request);
            default -> {
                if (!AssetLibrary.ACTIONS.contains(request.action())) {
                    throw new ApiFailure(422, "invalid_confirmation", "This action is unsupported.");
                }
                yield confirmLibrary(request);
            }
        };
    }

    private JsonNode confirmLibrary(Confirmation request) {
        UUID id = "add_asset".equals(request.action()) ? UUID.randomUUID() : request.assetId();
        if (id == null) throw new ApiFailure(422, "asset_required", "Choose an asset first.");
        var mutation = library.prepare(request, id);
        String hash = hash(json.createArrayNode().add(request.action())
                .add(request.assetId() == null ? null : request.assetId().toString())
                .add(request.expectedVersion()).add(canonical(request.fields())).toString());
        JsonNode result = json.valueToTree(new LibrarySaved(id, mutation.entityId(), mutation.message()));
        return saveOnce(request.requestId(), hash, result, mutation.write());
    }

    private JsonNode canonical(JsonNode node) {
        if (node.isArray()) {
            var array = json.createArrayNode();
            node.forEach(value -> array.add(canonical(value)));
            return array;
        }
        if (!node.isObject()) return node;
        var object = json.createObjectNode();
        node.properties().stream().sorted(java.util.Map.Entry.comparingByKey())
                .forEach(entry -> object.set(entry.getKey(), canonical(entry.getValue())));
        return object;
    }

    private JsonNode confirmAsset(Confirmation request) {
        if (request.assetId() != null || request.expectedVersion() != null
                || !request.fields().has("name")
                || request.fields().size() > (request.fields().has("category") ? 2 : 1)) {
            throw new ApiFailure(422, "invalid_confirmation", "Review the asset name and optional category.");
        }

        String name = field(request.fields().get("name"), 160, "Asset name", true);
        String category = field(request.fields().get("category"), 80, "Category", false);
        String hash = hash(json.createArrayNode().add(request.action()).add(name).add(category).toString());

        UUID id = UUID.randomUUID();
        JsonNode result = json.valueToTree(new Saved(id, "Asset saved."));
        return saveOnce(request.requestId(), hash, result, () -> {
            throw new ApiFailure(422, "profile_required", "Enter the product, brand, purchase source, price and currency.");
        });
    }

    Warranty warranty(UUID id) {
        return db.sql("SELECT expires_on, version, provider, terms FROM warranty WHERE asset_id = :id AND primary_coverage")
                .param("id", id).query((row, index) ->
                        new Warranty(row.getObject("expires_on", LocalDate.class), row.getLong("version"),
                                row.getString("provider"), row.getString("terms")))
                .optional().orElse(null);
    }

    private JsonNode confirmWarranty(Confirmation request) {
        UUID id = request.assetId();
        Long version = request.expectedVersion();
        var names = request.fields().fieldNames();
        boolean known = true;
        while (names.hasNext()) known &= java.util.Set.of("expiresOn", "provider", "terms").contains(names.next());
        if (id == null || version == null || version < 0 || !known) {
            throw new ApiFailure(422, "invalid_warranty", "Review the asset, expiry, and saved version.");
        }
        LocalDate date = dateField(request.fields().get("expiresOn"), "Warranty expiry", true);
        // The provider and description are optional; when they are not sent, the saved ones stay as they are.
        boolean details = request.fields().has("provider") || request.fields().has("terms");
        String provider = blankToNull(field(request.fields().get("provider"), 160, "Provider", false));
        String terms = blankToNull(field(request.fields().get("terms"), 2000, "Description", false));
        var payload = json.createArrayNode().add(request.action()).add(id.toString()).add(version).add(date.toString());
        if (details) payload.add(String.valueOf(provider)).add(String.valueOf(terms));
        JsonNode result = json.valueToTree(new Saved(id, "Warranty expiry saved."));
        return saveOnce(request.requestId(), hash(payload.toString()), result, () -> updateWarranty(id, date, version, details, provider, terms));
    }

    List<ServiceEvent> serviceHistory(UUID id) {
        return serviceEvents(id, Integer.MAX_VALUE);
    }

    ServiceEvent latestService(UUID id) {
        return serviceEvents(id, 1).stream().findFirst().orElse(null);
    }

    private List<ServiceEvent> serviceEvents(UUID id, int limit) {
        return db.sql("""
                SELECT id, completed_on, next_on, description FROM service_event WHERE asset_id = :id AND general_service
                ORDER BY completed_on DESC, entry_order DESC LIMIT :limit
                """).param("id", id).param("limit", limit).query((row, index) ->
                new ServiceEvent(row.getObject("id", UUID.class), row.getObject("completed_on", LocalDate.class),
                        row.getObject("next_on", LocalDate.class), row.getString("description"))).list();
    }

    private JsonNode confirmService(Confirmation request) {
        UUID assetId = request.assetId();
        if (assetId == null || request.expectedVersion() != null) {
            throw new ApiFailure(422, "invalid_service", "Select an asset for the completed service.");
        }
        var fields = request.fields();
        var names = fields.fieldNames();
        while (names.hasNext()) {
            if (!java.util.Set.of("completedOn", "nextOn", "description").contains(names.next())) {
                throw new ApiFailure(422, "invalid_service", "Send only the reviewed service fields.");
            }
        }
        LocalDate completed = pastDateField(fields.get("completedOn"), "Completed date", true);
        LocalDate next = dateField(fields.get("nextOn"), "Next service date", false);
        if (next != null && next.isBefore(completed)) {
            throw new ApiFailure(422, "invalid_service", "The next service date must be on or after completion.");
        }
        String description = field(fields.get("description"), 500, "Description", false);
        String hash = hash(json.createArrayNode().add(request.action()).add(assetId.toString())
                .add(completed.toString()).add(next == null ? null : next.toString()).add(description).toString());
        UUID serviceId = UUID.randomUUID();
        JsonNode result = json.valueToTree(new ServiceSaved(assetId, serviceId, "Service recorded."));
        return saveOnce(request.requestId(), hash, result, () -> {
            library.lock(assetId, false);
            db.sql("""
                    INSERT INTO service_event (id, asset_id, completed_on, next_on, description)
                    VALUES (:id, :asset, :completed, :next, :description)
                    """).param("id", serviceId).param("asset", assetId).param("completed", completed)
                    .param("next", next, java.sql.Types.DATE)
                    .param("description", description, java.sql.Types.VARCHAR).update();
        });
    }

    static LocalDate dateField(JsonNode value, String label, boolean required) {
        String text = field(value, 10, label, required);
        if (text == null) return null;
        try {
            LocalDate date = LocalDate.parse(text);
            if (text.length() == 10 && date.getYear() >= 1) return date;
        } catch (DateTimeParseException ignored) {
            // Return a stable API error for invalid dates.
        }
        throw new ApiFailure(422, "invalid_date", label + " must be a valid date in YYYY-MM-DD format.");
    }

    /** A date that cannot be in the future; one day of grace covers time zones ahead of UTC. */
    static LocalDate pastDateField(JsonNode value, String label, boolean required) {
        LocalDate date = dateField(value, label, required);
        if (date != null && date.isAfter(LocalDate.now(java.time.ZoneOffset.UTC).plusDays(1))) {
            throw new ApiFailure(422, "future_date", label + " can’t be in the future.");
        }
        return date;
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value.strip();
    }

    private void updateWarranty(UUID id, LocalDate date, long version, boolean details, String provider, String terms) {
        library.lock(id, false);
        int updated = version == 0
                ? db.sql("""
                        INSERT INTO warranty (asset_id, expires_on, provider, terms) VALUES (:id, :date, :provider, :terms)
                        ON CONFLICT (asset_id) WHERE primary_coverage DO NOTHING
                        """).param("id", id).param("date", date).param("provider", provider).param("terms", terms).update()
                : db.sql("""
                        UPDATE warranty SET expires_on = :date, version = version + 1,
                          provider = CASE WHEN :details THEN :provider ELSE provider END,
                          terms = CASE WHEN :details THEN :terms ELSE terms END
                        WHERE asset_id = :id AND primary_coverage AND version = :version
                        """).param("id", id).param("date", date).param("version", version)
                        .param("details", details).param("provider", provider).param("terms", terms).update();
        if (updated == 0) throw new StaleWarranty(warranty(id));
    }

    private JsonNode saveOnce(UUID requestId, String hash, JsonNode result, Runnable write) {
        int reserved = db.sql("""
                INSERT INTO confirmation (request_id, payload_hash, result)
                VALUES (:key, :hash, CAST(:result AS jsonb))
                ON CONFLICT (request_id) DO NOTHING
                """).param("key", requestId).param("hash", hash)
                .param("result", result.toString()).update();
        if (reserved == 0) {
            Receipt receipt = db.sql("SELECT payload_hash, result FROM confirmation WHERE request_id = :key")
                    .param("key", requestId)
                    .query((row, index) -> new Receipt(row.getString("payload_hash"),
                            readResult(row.getString("result")))).single();
            if (!hash.equals(receipt.payloadHash())) {
                throw new ApiFailure(409, "confirmation_conflict", "This confirmation was already used. Review your changes again.");
            }
            return receipt.result();
        }

        write.run();
        return result;
    }

    private JsonNode readResult(String result) {
        try {
            return json.readTree(result);
        } catch (com.fasterxml.jackson.core.JsonProcessingException error) {
            throw new IllegalStateException("Invalid stored confirmation result", error);
        }
    }

    static String field(JsonNode value, int limit, String label, boolean required) {
        if (!required && (value == null || value.isNull())) {
            return null;
        }
        if (value == null || !value.isTextual()) {
            throw new ApiFailure(422, "invalid_field", label + " must be text.");
        }
        String text = value.textValue().strip();
        if ((required && text.isEmpty()) || text.codePointCount(0, text.length()) > limit
                || text.codePoints().anyMatch(Character::isISOControl)) {
            throw new ApiFailure(422, "invalid_field", label + " must contain valid text up to " + limit + " characters.");
        }
        return text.isEmpty() ? null : text;
    }

    private static String hash(String payload) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(payload.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException error) {
            throw new IllegalStateException(error);
        }
    }
}
