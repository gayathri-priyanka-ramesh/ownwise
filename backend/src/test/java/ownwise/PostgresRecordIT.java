package ownwise;

import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;

import java.time.LocalDate;
import java.time.ZoneId;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class PostgresRecordIT {
    @Autowired TestRestTemplate http;
    @Autowired JdbcClient db;
    @Autowired DeletedAssetPurge purge;

    UUID asset;

    @BeforeEach
    void createAsset() {
        var result = http.postForEntity("/api/confirmations", Map.of("requestId", UUID.randomUUID(),
                "action", "add_asset", "fields", Map.of("product", "Verification " + UUID.randomUUID(), "brand", "Demo", "purchaseSource", "Demo shop", "purchasePrice", "10", "purchaseCurrency", "INR")), JsonNode.class);
        assertThat(result.getStatusCode().value()).isEqualTo(200);
        asset = UUID.fromString(result.getBody().get("assetId").asText());
    }

    @Test
    void concurrentReplayAfterDroppedResponseAppendsOneService() {
        var payload = service("2024-02-29", "2024-08-29", "Inspection");
        http.postForEntity("/api/confirmations", payload, JsonNode.class); // Client discards the first response.
        var first = CompletableFuture.supplyAsync(() -> http.postForEntity("/api/confirmations", payload, JsonNode.class));
        var second = CompletableFuture.supplyAsync(() -> http.postForEntity("/api/confirmations", payload, JsonNode.class));
        assertThat(first.join().getStatusCode().value()).isEqualTo(200);
        assertThat(second.join().getBody()).isEqualTo(first.join().getBody());
        assertThat(detail().get("serviceHistory").size()).isEqualTo(1);
        assertThat(detail().get("serviceHistory").get(0).get("id").asText())
                .isEqualTo(first.join().getBody().get("serviceId").asText());

        payload.put("fields", Map.of("completedOn", "2024-02-29", "description", "Changed"));
        assertThat(http.postForEntity("/api/confirmations", payload, JsonNode.class).getStatusCode().value()).isEqualTo(409);
        assertThat(detail().get("serviceHistory").size()).isEqualTo(1);
    }

    @Test
    void concurrentWarrantyEditorsReceiveTheWinningVersion() {
        var first = CompletableFuture.supplyAsync(() -> http.postForEntity("/api/confirmations",
                warranty("2027-11-30"), JsonNode.class));
        var second = CompletableFuture.supplyAsync(() -> http.postForEntity("/api/confirmations",
                warranty("2028-01-31"), JsonNode.class));
        var outcomes = java.util.List.of(first.join(), second.join());
        assertThat(outcomes).extracting(result -> result.getStatusCode().value()).containsExactlyInAnyOrder(200, 409);
        var conflict = outcomes.stream().filter(result -> result.getStatusCode().value() == 409).findFirst().orElseThrow();
        assertThat(conflict.getBody().get("currentWarranty")).isEqualTo(detail().get("warranty"));
        assertThat(detail().get("warranty").get("version").asInt()).isEqualTo(1);
    }

    @Test
    void completedDateAndInsertionOrderGovernHistory() {
        assertThat(detail().get("warranty").isNull()).isTrue();
        assertThat(http.postForEntity("/api/confirmations", service("2026-11-29", "2027-05-29", "Recent"),
                JsonNode.class).getStatusCode().value()).isEqualTo(200);
        assertThat(http.postForEntity("/api/confirmations", service("2024-01-31", null, "Backdated"),
                JsonNode.class).getStatusCode().value()).isEqualTo(200);
        assertThat(http.postForEntity("/api/confirmations", service("2026-11-29", null, "Same day"),
                JsonNode.class).getStatusCode().value()).isEqualTo(200);
        var history = detail().get("serviceHistory");
        assertThat(history.get(0).get("description").asText()).isEqualTo("Same day");
        assertThat(history.get(0).get("nextOn").isNull()).isTrue();
        assertThat(history.get(2).get("description").asText()).isEqualTo("Backdated");
    }

    @Test
    void monthEndsAndBrowserTimeZoneAreResolvedInJava() {
        var preview = http.postForEntity("/api/service-date-preview",
                Map.of("completedOn", "2027-08-31", "interval", "six months"), JsonNode.class);
        assertThat(preview.getBody().get("nextOn").asText()).isEqualTo("2028-02-29");
        assertThat(WarrantyDates.resolve("Ambiguous 03/04/2027", "03/04/2027", LocalDate.of(2026, 11, 29))).isEmpty();
        for (String zone : java.util.List.of("Pacific/Kiritimati", "Pacific/Pago_Pago")) {
            ZoneId zoneId = ZoneId.of(zone);
            LocalDate before = LocalDate.now(zoneId);
            var draft = http.postForEntity("/api/interpretations", Map.of("text", "Serviced today, next service in six months.",
                    "timeZone", zone, "selectedAssetId", asset), JsonNode.class);
            var fields = draft.getBody().get("fields");
            LocalDate completed = LocalDate.parse(fields.get("completedOn").asText());
            assertThat(completed).isIn(before, LocalDate.now(zoneId));
            assertThat(fields.get("nextOn").asText()).isEqualTo(completed.plusMonths(6).toString());
        }
        assertThat(db.sql("SELECT count(*) FROM service_event WHERE asset_id = :id")
                .param("id", asset).query(Integer.class).single()).isZero();
    }

    @Test
    void deletedAssetsAreRemovedPermanentlyAfterNinetyDays() {
        assertThat(http.postForEntity("/api/confirmations", warranty("2027-01-31"), JsonNode.class).getStatusCode().value()).isEqualTo(200);
        assertThat(http.postForEntity("/api/confirmations", service("2026-11-01", null, "Checked"), JsonNode.class).getStatusCode().value()).isEqualTo(200);
        // Still restorable one day before the limit.
        db.sql("UPDATE asset SET deleted_at = now() - interval '89 days' WHERE id = :id").param("id", asset).update();
        purge.purge();
        assertThat(db.sql("SELECT count(*) FROM asset WHERE id = :id").param("id", asset).query(Integer.class).single()).isEqualTo(1);
        // Past the limit the asset and its warranty and service records are gone.
        db.sql("UPDATE asset SET deleted_at = now() - interval '91 days' WHERE id = :id").param("id", asset).update();
        assertThat(purge.purge()).isGreaterThanOrEqualTo(1);
        for (String table : java.util.List.of("warranty", "service_event")) {
            assertThat(db.sql("SELECT count(*) FROM " + table + " WHERE asset_id = :id").param("id", asset)
                    .query(Integer.class).single()).isZero();
        }
        assertThat(db.sql("SELECT count(*) FROM asset WHERE id = :id").param("id", asset).query(Integer.class).single()).isZero();
        // Active assets, including the demo household, are untouched.
        assertThat(db.sql("SELECT count(*) FROM asset WHERE serial_number LIKE 'DEMO-%' AND deleted_at IS NULL")
                .query(Integer.class).single()).isEqualTo(46);
    }

    private JsonNode detail() {
        return http.getForObject("/api/assets/" + asset, JsonNode.class);
    }

    private Map<String, Object> warranty(String expiry) {
        return Map.of("requestId", UUID.randomUUID(), "action", "set_warranty", "assetId", asset,
                "expectedVersion", 0, "fields", Map.of("expiresOn", expiry));
    }

    private Map<String, Object> service(String completed, String next, String description) {
        return new java.util.HashMap<>(Map.of("requestId", UUID.randomUUID(), "action", "record_service", "assetId", asset,
                "fields", Map.of("completedOn", completed, "nextOn", next == null ? "" : next, "description", description)));
    }
}
