package ownwise;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Currency;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static ownwise.Assets.dateField;
import static ownwise.Assets.field;

@Component
class AssetLibrary {
    static final Set<String> ACTIONS = Set.of("edit_asset", "delete_asset", "restore_asset", "add_part",
            "edit_part", "add_coverage", "record_maintenance", "delete_part", "delete_coverage", "delete_maintenance");
    private static final Set<String> ASSET_FIELDS = Set.of("product", "category", "nickname", "brand", "model",
            "color", "location", "serialNumber", "purchasedOn", "purchasePrice", "purchaseCurrency", "purchaseSource", "recurringService", "notes", "specifications", "imageData");
    private static final Set<String> PART_FIELDS = Set.of("name", "position", "brand", "model", "specifications",
            "purchasePrice", "purchaseCurrency", "installedOn");
    private static final Set<String> PART_ACTIONS = Set.of("inspected", "cleaned", "repaired", "replaced");

    record Mutation(UUID entityId, String message, Runnable write) {}
    record AssetState(long version, boolean deleted) {}
    record PartState(long version, LocalDate installedOn, LocalDate removedOn) {}
    record PartWork(UUID partId, JsonNode newPart, String action, JsonNode replacement, Cost charge) {}
    record Cost(BigDecimal amount, String currency) {}

    private final JdbcClient db;
    private final ObjectMapper json;
    private final ProductCatalog catalog;
    private final ProductImages images;

    AssetLibrary(JdbcClient db, ObjectMapper json, ProductCatalog catalog, ProductImages images) {
        this.db = db;
        this.json = json;
        this.catalog = catalog;
        this.images = images;
    }

    Mutation prepare(Assets.Confirmation request, UUID id) {
        return switch (request.action()) {
            case "add_asset", "edit_asset" -> assetMutation(request, id);
            case "delete_asset", "restore_asset" -> visibilityMutation(request, id);
            case "add_part", "edit_part" -> partMutation(request, id);
            case "add_coverage" -> coverageMutation(request, id);
            case "record_maintenance" -> maintenanceMutation(request, id);
            case "delete_part" -> deletePart(request, id);
            case "delete_coverage" -> deleteCoverage(request, id);
            case "delete_maintenance" -> deleteMaintenance(request, id);
            default -> throw invalid("Choose a supported library action.");
        };
    }

    private Mutation assetMutation(Assets.Confirmation request, UUID id) {
        var f = request.fields();
        checkFields(f, ASSET_FIELDS);
        String product = text(f, "product", 160, true);
        var match = catalog.resolve(product, text(f, "category", 80, false));
        byte[] image = images.prepare(f.get("imageData"));
        var cost = cost(f, "purchasePrice", "purchaseCurrency");
        var recurrence = f.get("recurringService");
        if (recurrence != null && !recurrence.isNull() && !recurrence.isBoolean()) {
            throw invalid("Choose a recurring service preference.");
        }
        boolean recurring = recurrence == null || recurrence.isNull() ? match.recurringService() : recurrence.booleanValue();
        Map<String, Object> values = params("id", id, "product", match.product(), "category", match.category(),
                "nickname", text(f, "nickname", 160, false), "brand", text(f, "brand", 120, false),
                "model", text(f, "model", 120, false), "color", text(f, "color", 80, false),
                "location", text(f, "location", 160, false), "serial", text(f, "serialNumber", 160, false),
                "purchased", Assets.pastDateField(f.get("purchasedOn"), "Purchase date", false),
                "price", cost.amount(), "currency", cost.currency(), "notes", multiline(f.get("notes"), "Notes"),
                "source", text(f, "purchaseSource", 160, false), "recurring", recurring,
                "specs", specs(f.get("specifications")), "catalogProduct", match.productId());
        if (f.get("specifications") != null && f.get("specifications").isObject()) {
            var names = new java.util.ArrayList<String>();
            f.get("specifications").fieldNames().forEachRemaining(names::add);
            String misplaced = catalog.misplacedSpecification(match.productId(), names);
            if (misplaced != null) {
                throw invalid(misplaced + " does not apply to " + match.product() + ". Remove it or choose another product.");
            }
        }
        if ("add_asset".equals(request.action())) {
            if (request.assetId() != null || request.expectedVersion() != null) throw invalid("New assets have no saved version.");
            return new Mutation(id, "Asset saved.", () -> {
                validateProfile(values);
                db.sql("""
                    INSERT INTO asset (id, name, product, category, nickname, brand, model, color, location,
                    serial_number, purchased_on, purchase_price, purchase_currency, notes, specifications, purchase_source,
                    recurring_service, catalog_product_id)
                    VALUES (:id, :product, :product, :category, :nickname, :brand, :model, :color, :location,
                    :serial, :purchased, :price, :currency, :notes, CAST(:specs AS jsonb), :source, :recurring, :catalogProduct)
                    """).params(values).update();
                images.save(id, f.has("imageData"), image);
            });
        }
        long version = version(request);
        return new Mutation(id, "Asset updated.", () -> {
            checkAssetVersion(lock(id, false), version);
            validateProfile(values);
            db.sql("""
                    UPDATE asset SET name = :product, product = :product, category = :category,
                    nickname = :nickname, brand = :brand, model = :model, color = :color, location = :location,
                    serial_number = :serial, purchased_on = :purchased, purchase_price = :price,
                    purchase_currency = :currency, notes = :notes, specifications = CAST(:specs AS jsonb),
                    purchase_source = :source, recurring_service = :recurring, catalog_product_id = :catalogProduct,
                    version = version + 1 WHERE id = :id
                    """).params(values).update();
            images.save(id, f.has("imageData"), image);
        });
    }

    private void validateProfile(Map<String, Object> values) {
        if (values.get("brand") == null || values.get("source") == null || values.get("price") == null) {
            throw invalid("What are the brand, purchase source, price and currency?");
        }
        // Serialize confirmations for the same canonical product, including concurrent first additions.
        db.sql("SELECT pg_advisory_xact_lock(hashtextextended(lower(:product), 0))")
                .param("product", values.get("product")).query((rs, row) -> true).single();
        boolean conflict = db.sql("""
                SELECT EXISTS (SELECT 1 FROM asset WHERE id <> :id AND deleted_at IS NULL
                  AND lower(product) = lower(:product)
                  AND (CAST(:nickname AS text) IS NULL OR lower(nickname) = lower(:nickname)))
                """).params(values).query(Boolean.class).single();
        if (conflict) throw invalid("Another asset of this type exists. What distinct nickname should this one use?");
    }

    private Mutation visibilityMutation(Assets.Confirmation request, UUID id) {
        checkFields(request.fields(), Set.of());
        long version = version(request);
        boolean restore = "restore_asset".equals(request.action());
        return new Mutation(id, restore ? "Asset restored." : "Asset deleted. You can restore it from Deleted assets for " + DeletedAssetPurge.DEFAULT_DAYS + " days.", () -> {
            var state = lock(id, true);
            checkAssetVersion(state, version);
            if (state.deleted() != restore) throw stale("The asset’s deletion status changed. Reopen the asset to review.");
            db.sql(restore
                    ? "UPDATE asset SET deleted_at = NULL, version = version + 1 WHERE id = :id"
                    : "UPDATE asset SET deleted_at = now(), version = version + 1 WHERE id = :id").param("id", id).update();
        });
    }

    private Mutation partMutation(Assets.Confirmation request, UUID asset) {
        boolean edit = "edit_part".equals(request.action());
        var fields = request.fields();
        var allowed = new HashSet<>(PART_FIELDS);
        if (edit) allowed.add("partId");
        checkFields(fields, allowed);
        UUID part = edit ? uuid(fields.get("partId"), true) : UUID.randomUUID();
        long version = edit ? version(request) : 0;
        LocalDate installed = dateField(fields.get("installedOn"), "Installation date", false);
        var values = partValues(fields, asset, part, installed, null);
        return new Mutation(part, edit ? "Part updated." : "Part installed.", () -> {
            lock(asset, false);
            if (!edit) {
                insertPart(values);
                return;
            }
            var state = partState(asset, part);
            if (state.version() != version) throw stale("The part changed. Reopen it before editing.");
            if (installed != null && state.removedOn() != null && installed.isAfter(state.removedOn())) {
                throw invalid("Installation cannot follow removal.");
            }
            db.sql("""
                    UPDATE asset_part SET name = :name, position = :position, brand = :brand, model = :model,
                    specifications = CAST(:specs AS jsonb), purchase_price = :price, purchase_currency = :currency,
                    installed_on = :installed, version = version + 1 WHERE asset_id = :asset AND id = :id
                    """).params(values).update();
        });
    }

    private Map<String, Object> partValues(JsonNode fields, UUID asset, UUID part, LocalDate installed, UUID predecessor) {
        var cost = cost(fields, "purchasePrice", "purchaseCurrency");
        return params("id", part, "asset", asset, "name", text(fields, "name", 160, true),
                "position", text(fields, "position", 120, false), "brand", text(fields, "brand", 120, false),
                "model", text(fields, "model", 120, false), "specs", specs(fields.get("specifications")),
                "price", cost.amount(), "currency", cost.currency(), "installed", installed, "predecessor", predecessor);
    }

    private void insertPart(Map<String, Object> values) {
        db.sql("""
                INSERT INTO asset_part (id, asset_id, name, position, brand, model, specifications,
                purchase_price, purchase_currency, installed_on, predecessor_id)
                VALUES (:id, :asset, :name, :position, :brand, :model, CAST(:specs AS jsonb),
                :price, :currency, :installed, :predecessor)
                """).params(values).update();
    }

    private Mutation coverageMutation(Assets.Confirmation request, UUID asset) {
        var f = request.fields();
        checkFields(f, Set.of("partId", "newPart", "label", "provider", "startsOn", "expiresOn", "terms", "extended", "price", "priceCurrency"));
        // Only a separately purchased (extended) warranty has a price of its own.
        JsonNode flag = f.get("extended");
        if (flag != null && !flag.isNull() && !flag.isBoolean()) throw invalid("Extended warranty must be true or false.");
        boolean extended = flag != null && flag.asBoolean();
        Cost price = cost(f, "price", "priceCurrency");
        if (!extended && price.amount() != null) throw invalid("Only an extended warranty has a price.");
        UUID savedPart = uuid(f.get("partId"), false);
        // The warranty can cover the whole product, a saved part, or a part added in the same step.
        JsonNode newPart = f.get("newPart");
        boolean addPart = newPart != null && !newPart.isNull();
        if (addPart && savedPart != null) throw invalid("Choose a saved part or add a new one.");
        if (addPart) checkFields(newPart, PART_FIELDS);
        UUID part = addPart ? UUID.randomUUID() : savedPart;
        var partValues = addPart ? partValues(newPart, asset, part,
                dateField(newPart.get("installedOn"), "Installation date", false), null) : null;
        UUID id = UUID.randomUUID();
        LocalDate start = dateField(f.get("startsOn"), "Coverage start", false);
        LocalDate expiry = dateField(f.get("expiresOn"), "Coverage expiry", true);
        if (start != null && expiry.isBefore(start)) throw invalid("Coverage expiry cannot precede its start.");
        String given = text(f, "label", 160, false);
        String label = given != null ? given : addPart ? (String) partValues.get("name") : part == null ? "Whole product" : null;
        var values = params("id", id, "asset", asset, "part", part, "label", label,
                "provider", text(f, "provider", 160, false), "start", start, "expiry", expiry,
                "terms", multiline(f.get("terms"), "Terms"), "extended", extended,
                "price", price.amount(), "currency", price.currency());
        return new Mutation(id, "Coverage saved.", () -> {
            lock(asset, false);
            if (addPart) insertPart(partValues);
            else if (part != null) partState(asset, part);
            if (values.get("label") == null) {
                values.put("label", db.sql("SELECT name FROM asset_part WHERE id = :part").param("part", part)
                        .query(String.class).single());
            }
            boolean primary = part == null && "Whole product".equalsIgnoreCase(label)
                    && db.sql("SELECT count(*) FROM warranty WHERE asset_id = :asset AND primary_coverage")
                    .param("asset", asset).query(Integer.class).single() == 0;
            values.put("primary", primary);
            db.sql("""
                    INSERT INTO warranty (id, asset_id, part_id, label, provider, starts_on, expires_on,
                    terms, version, primary_coverage, extended, price, price_currency)
                    VALUES (:id, :asset, :part, :label, :provider, :start, :expiry, :terms, 1, :primary, :extended, :price, :currency)
                    """).params(values).update();
        });
    }

    private static final String PART_IN_USE = """
            (EXISTS (SELECT 1 FROM part_action pa WHERE pa.part_id = asset_part.id OR pa.successor_id = asset_part.id)
             OR EXISTS (SELECT 1 FROM warranty w WHERE w.part_id = asset_part.id)
             OR EXISTS (SELECT 1 FROM asset_part next WHERE next.predecessor_id = asset_part.id))""";

    /** Removes a part added by mistake. A part with a warranty or service history must have those deleted first. */
    private Mutation deletePart(Assets.Confirmation request, UUID asset) {
        checkFields(request.fields(), Set.of("partId"));
        UUID part = uuid(request.fields().get("partId"), true);
        return new Mutation(part, "Part deleted.", () -> {
            lock(asset, false);
            partState(asset, part);
            boolean inUse = db.sql("SELECT " + PART_IN_USE + " FROM asset_part WHERE asset_id = :asset AND id = :part")
                    .param("asset", asset).param("part", part).query(Boolean.class).single();
            if (inUse) throw new ApiFailure(409, "part_in_use",
                    "This part has a warranty or service history. Delete those records first.");
            db.sql("DELETE FROM asset_part WHERE asset_id = :asset AND id = :part").param("asset", asset).param("part", part).update();
        });
    }

    private Mutation deleteCoverage(Assets.Confirmation request, UUID asset) {
        checkFields(request.fields(), Set.of("coverageId"));
        UUID coverage = uuid(request.fields().get("coverageId"), true);
        return new Mutation(coverage, "Warranty deleted.", () -> {
            lock(asset, false);
            int deleted = db.sql("DELETE FROM warranty WHERE asset_id = :asset AND id = :id")
                    .param("asset", asset).param("id", coverage).update();
            if (deleted == 0) throw stale("This warranty was already removed. Reopen the asset.");
        });
    }

    /** Deletes a service visit. A replacement recorded in the visit is undone when the new part has no later records. */
    private Mutation deleteMaintenance(Assets.Confirmation request, UUID asset) {
        checkFields(request.fields(), Set.of("visitId"));
        UUID visit = uuid(request.fields().get("visitId"), true);
        return new Mutation(visit, "Service record deleted.", () -> {
            lock(asset, false);
            boolean exists = db.sql("SELECT EXISTS (SELECT 1 FROM service_event WHERE asset_id = :asset AND id = :id)")
                    .param("asset", asset).param("id", visit).query(Boolean.class).single();
            if (!exists) throw stale("This service record was already removed. Reopen the asset.");
            record Replaced(UUID part, UUID successor) {}
            var replaced = db.sql("SELECT part_id, successor_id FROM part_action WHERE event_id = :id AND successor_id IS NOT NULL")
                    .param("id", visit).query((row, index) -> new Replaced(row.getObject("part_id", UUID.class),
                            row.getObject("successor_id", UUID.class))).list();
            for (var item : replaced) {
                boolean later = db.sql("""
                        SELECT EXISTS (SELECT 1 FROM part_action pa WHERE pa.part_id = :part AND pa.event_id <> :id)
                          OR EXISTS (SELECT 1 FROM warranty w WHERE w.part_id = :part)
                          OR EXISTS (SELECT 1 FROM asset_part next WHERE next.predecessor_id = :part)
                        """).param("part", item.successor()).param("id", visit).query(Boolean.class).single();
                if (later) throw new ApiFailure(409, "replacement_in_use",
                        "The part fitted at this visit has later records. Delete those first.");
            }
            db.sql("DELETE FROM part_action WHERE event_id = :id").param("id", visit).update();
            for (var item : replaced) {
                db.sql("DELETE FROM asset_part WHERE id = :part").param("part", item.successor()).update();
                db.sql("UPDATE asset_part SET removed_on = NULL, version = version + 1 WHERE id = :part")
                        .param("part", item.part()).update();
            }
            db.sql("DELETE FROM service_event WHERE asset_id = :asset AND id = :id").param("asset", asset).param("id", visit).update();
        });
    }

    private Mutation maintenanceMutation(Assets.Confirmation request, UUID asset) {
        var f = request.fields();
        checkFields(f, Set.of("completedOn", "generalService", "nextOn", "provider", "totalCost", "costCurrency", "description", "actions"));
        LocalDate completed = Assets.pastDateField(f.get("completedOn"), "Visit date", true);
        LocalDate next = dateField(f.get("nextOn"), "Next general service", false);
        if (!f.path("generalService").isBoolean()) throw invalid("Choose whether general service was performed.");
        boolean general = f.get("generalService").booleanValue();
        if (next != null && (!general || next.isBefore(completed))) throw invalid("The next date belongs to general service and cannot precede the visit.");
        var work = actions(f.get("actions"));
        if (!general && work.isEmpty()) throw invalid("Select general service or add part work.");
        var cost = cost(f, "totalCost", "costCurrency");
        UUID event = UUID.randomUUID();
        var values = params("id", event, "asset", asset, "completed", completed, "next", next, "general", general,
                "description", multiline(f.get("description"), "Visit notes"), "provider", text(f, "provider", 160, false),
                "cost", cost.amount(), "currency", cost.currency());
        return new Mutation(event, "Maintenance recorded.", () -> {
            lock(asset, false);
            db.sql("""
                    INSERT INTO service_event (id, asset_id, completed_on, next_on, description, general_service,
                    provider, total_cost, cost_currency)
                    VALUES (:id, :asset, :completed, :next, :description, :general, :provider, :cost, :currency)
                    """).params(values).update();
            for (var action : work) appendPartWork(asset, event, completed, action);
        });
    }

    private List<PartWork> actions(JsonNode input) {
        if (input == null || input.isNull()) return List.of();
        if (!input.isArray() || input.size() > 30) throw invalid("Use up to 30 part actions per visit.");
        var result = new ArrayList<PartWork>();
        var seen = new HashSet<String>();
        for (var f : input) {
            checkFields(f, Set.of("partId", "newPart", "action", "replacement", "charge", "chargeCurrency"));
            UUID part = uuid(f.get("partId"), false);
            JsonNode newPart = f.get("newPart");
            boolean customPart = newPart != null && !newPart.isNull();
            if ((part != null) == customPart) throw invalid("Choose one saved or new part for each action.");
            if (customPart) checkFields(newPart, PART_FIELDS);
            String action = text(f, "action", 12, true);
            if (!PART_ACTIONS.contains(action) || (part != null && !seen.add(part + ":" + action))) throw invalid("Choose a distinct supported part action.");
            JsonNode replacement = f.get("replacement");
            if ("replaced".equals(action)) {
                var allowed = new HashSet<>(PART_FIELDS);
                allowed.remove("installedOn");
                checkFields(replacement, allowed);
            } else if (replacement != null && !replacement.isNull()) {
                throw invalid("Only replacement work creates a successor part.");
            }
            result.add(new PartWork(part, newPart, action, replacement, cost(f, "charge", "chargeCurrency")));
        }
        // Other work at a visit is recorded before retiring the physical part.
        result.sort(java.util.Comparator.comparing(work -> "replaced".equals(work.action())));
        return result;
    }

    private void appendPartWork(UUID asset, UUID event, LocalDate date, PartWork work) {
        UUID partId = work.partId();
        if (partId == null) {
            partId = UUID.randomUUID();
            var installed = dateField(work.newPart().get("installedOn"), "Installation date", false);
            if (installed != null && installed.isAfter(date)) throw invalid("Installation cannot follow the visit.");
            insertPart(partValues(work.newPart(), asset, partId, installed, null));
        }
        var state = partState(asset, partId);
        if ((state.installedOn() != null && date.isBefore(state.installedOn()))
                || (state.removedOn() != null && date.isAfter(state.removedOn()))) {
            throw invalid("The visit falls outside the selected part’s installation dates.");
        }
        UUID successor = null;
        if ("replaced".equals(work.action())) {
            if (state.removedOn() != null) throw stale("This part has already been replaced.");
            // Reject a backdated retirement that would make later work refer to an inactive part.
            boolean laterWork = db.sql("""
                    SELECT EXISTS (SELECT 1 FROM part_action pa JOIN service_event se ON se.id = pa.event_id
                    WHERE pa.part_id = :part AND se.completed_on > :date)
                    """).param("part", partId).param("date", date).query(Boolean.class).single();
            if (laterWork) throw invalid("Replacement cannot precede later work already recorded for this part.");
            successor = UUID.randomUUID();
            insertPart(partValues(work.replacement(), asset, successor, date, partId));
            db.sql("UPDATE asset_part SET removed_on = :date, version = version + 1 WHERE id = :part")
                    .param("date", date).param("part", partId).update();
        }
        db.sql("""
                INSERT INTO part_action (asset_id, event_id, part_id, action, successor_id, charge, charge_currency)
                VALUES (:asset, :event, :part, :action, :successor, :charge, :currency)
                """).params(params("asset", asset, "event", event, "part", partId,
                "action", work.action(), "successor", successor, "charge", work.charge().amount(),
                "currency", work.charge().currency())).update();
    }

    AssetState lock(UUID asset, boolean includeDeleted) {
        var state = db.sql("SELECT version, deleted_at IS NOT NULL AS deleted FROM asset WHERE id = :id FOR UPDATE")
                .param("id", asset).query(AssetState.class).optional().orElseThrow(AssetLibrary::missing);
        if (state.deleted() && !includeDeleted) throw missing();
        return state;
    }

    private PartState partState(UUID asset, UUID part) {
        return db.sql("SELECT version, installed_on, removed_on FROM asset_part WHERE asset_id = :asset AND id = :part")
                .param("asset", asset).param("part", part).query((row, index) -> new PartState(row.getLong("version"),
                        row.getObject("installed_on", LocalDate.class), row.getObject("removed_on", LocalDate.class)))
                .optional().orElseThrow(() -> invalid("Choose a part belonging to this asset."));
    }

    JsonNode detail(UUID asset) {
        JsonNode detail = db.sql("""
                SELECT jsonb_build_object(
                  'profile', (SELECT to_jsonb(p) FROM (
                    SELECT product, nickname, brand, model, color, location, serial_number AS "serialNumber",
                      purchased_on AS "purchasedOn", purchase_price AS "purchasePrice", purchase_currency AS "purchaseCurrency",
                      notes, specifications, version, deleted_at AS "deletedAt", legacy_label AS "legacyLabel",
                      purchase_source AS "purchaseSource", recurring_service AS "recurringService",
                      catalog_product_id AS "catalogProductId" FROM asset WHERE id = :id
                  ) p),
                  'parts', (SELECT COALESCE(jsonb_agg(to_jsonb(p)), '[]') FROM (
                    SELECT id, name, position, brand, model, specifications, purchase_price AS "purchasePrice",
                      purchase_currency AS "purchaseCurrency", installed_on AS "installedOn", removed_on AS "removedOn",
                      predecessor_id AS "predecessorId", version,
                      (EXISTS (SELECT 1 FROM part_action pa WHERE pa.part_id = asset_part.id OR pa.successor_id = asset_part.id)
                       OR EXISTS (SELECT 1 FROM warranty w WHERE w.part_id = asset_part.id)
                       OR EXISTS (SELECT 1 FROM asset_part next WHERE next.predecessor_id = asset_part.id)) AS "inUse"
                    FROM asset_part WHERE asset_id = :id ORDER BY removed_on NULLS FIRST, name, id
                  ) p),
                  'coverages', (SELECT COALESCE(jsonb_agg(to_jsonb(w)), '[]') FROM (
                    SELECT id, label, part_id AS "partId", provider, starts_on AS "startsOn", expires_on AS "expiresOn",
                      terms, primary_coverage AS "primaryCoverage", extended, price, price_currency AS "priceCurrency" FROM warranty WHERE asset_id = :id ORDER BY primary_coverage DESC, expires_on, id
                  ) w),
                  'maintenance', (SELECT COALESCE(jsonb_agg(to_jsonb(e)), '[]') FROM (
                    SELECT id, completed_on AS "completedOn", next_on AS "nextOn", general_service AS "generalService",
                      provider, description, total_cost AS "totalCost", cost_currency AS "costCurrency",
                      (SELECT COALESCE(jsonb_agg(jsonb_build_object('partId', pa.part_id, 'action', pa.action,
                        'successorId', pa.successor_id, 'charge', pa.charge, 'chargeCurrency', pa.charge_currency) ORDER BY pa.part_id, pa.action), '[]') FROM part_action pa WHERE pa.event_id = se.id) AS actions
                    FROM service_event se WHERE asset_id = :id ORDER BY completed_on DESC, entry_order DESC
                  ) e))
                """).param("id", asset).query((row, index) -> parse(row.getString(1))).single();
        if (detail.get("profile") instanceof com.fasterxml.jackson.databind.node.ObjectNode profile
                && profile.path("recurringService").isNull()) {
            var matches = catalog.matches(profile.path("product").asText());
            profile.put("recurringService", matches.size() == 1 && matches.getFirst().recurringService());
        }
        return detail;
    }

    private JsonNode parse(String value) {
        try {
            return json.readTree(value);
        } catch (com.fasterxml.jackson.core.JsonProcessingException error) {
            throw new IllegalStateException("Invalid stored asset details", error);
        }
    }

    private static void checkFields(JsonNode value, Set<String> allowed) {
        if (value == null || !value.isObject()) throw invalid("A reviewed object is required.");
        var names = value.fieldNames();
        while (names.hasNext()) {
            if (!allowed.contains(names.next())) throw invalid("Only fields belonging to this action are accepted.");
        }
    }

    private String specs(JsonNode value) {
        if (value == null || value.isNull()) return "{}";
        if (!value.isObject() || value.size() > 30) throw invalid("Enter up to 30 named text specifications.");
        var cleaned = json.createObjectNode();
        for (var entry : value.properties()) {
            String key = field(json.getNodeFactory().textNode(entry.getKey()), 80, "Specification name", true);
            if (cleaned.has(key)) throw invalid("Specification names must be distinct.");
            cleaned.put(key, field(entry.getValue(), 240, "Specification value", true));
        }
        return cleaned.toString();
    }

    private static Cost cost(JsonNode f, String priceKey, String currencyKey) {
        JsonNode amount = f.get(priceKey);
        String currency = text(f, currencyKey, 3, false);
        String value = amount != null && (amount.isNumber() || amount.isTextual()) ? amount.asText().strip() : "";
        if (amount != null && !amount.isNull() && !amount.isNumber() && !amount.isTextual()) throw invalid("Enter a valid price.");
        if (value.isEmpty() && currency == null) return new Cost(null, null);
        if (!value.matches("[0-9]{1,12}(?:\\.[0-9]{1,2})?") || currency == null) {
            throw invalid("Enter a nonnegative price and a three-letter currency together.");
        }
        try {
            String code = Currency.getInstance(currency.toUpperCase(java.util.Locale.ROOT)).getCurrencyCode();
            return new Cost(new BigDecimal(value), code);
        } catch (IllegalArgumentException error) {
            throw invalid("Enter a recognised currency code.");
        }
    }

    private static String multiline(JsonNode node, String label) {
        if (node == null || node.isNull()) return null;
        if (!node.isTextual()) throw invalid(label + " must be text.");
        String value = node.textValue().strip();
        if (value.length() > 2000 || value.codePoints().anyMatch(c -> Character.isISOControl(c)
                && c != '\n' && c != '\r' && c != '\t')) throw invalid(label + " must contain up to 2000 characters.");
        return value.isEmpty() ? null : value;
    }

    private static String text(JsonNode f, String key, int limit, boolean required) {
        return field(f.get(key), limit, key, required);
    }

    private static UUID uuid(JsonNode node, boolean required) {
        String value = field(node, 36, "Part ID", required);
        if (value == null) return null;
        try {
            UUID id = UUID.fromString(value);
            if (id.toString().equalsIgnoreCase(value)) return id;
        } catch (IllegalArgumentException ignored) {
            // Keep identifier errors stable across library operations.
        }
        throw invalid("Choose a valid part ID.");
    }

    private static long version(Assets.Confirmation request) {
        if (request.expectedVersion() == null || request.expectedVersion() < 1) throw invalid("Review the current record version.");
        return request.expectedVersion();
    }

    private static void checkAssetVersion(AssetState state, long version) {
        if (state.version() != version) throw stale("The asset changed. Reopen it before confirming.");
    }

    private static ApiFailure stale(String message) { return new ApiFailure(409, "stale_record", message); }
    private static ApiFailure invalid(String message) { return new ApiFailure(422, "invalid_library_fields", message); }
    private static ApiFailure missing() { return new ApiFailure(404, "asset_not_found", "This asset could not be found."); }

    private static Map<String, Object> params(Object... entries) {
        Map<String, Object> values = new LinkedHashMap<>();
        for (int i = 0; i < entries.length; i += 2) values.put((String) entries[i], entries[i + 1]);
        return values;
    }
}
