package ownwise;

import com.fasterxml.jackson.databind.JsonNode;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.dao.DataAccessException;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api")
class AssetApi {
    record Status(String storage, String voice) {}
    record SearchResults(List<Assets.Asset> items) {}
    record Detail(UUID id, String name, String category, String displayName, boolean hasImage, Assets.Warranty warranty, List<Assets.ServiceEvent> serviceHistory, JsonNode library,
                  String catalogProductId, String defaultImage) {}

    private final Assets assets;
    private final VoiceWorker worker;

    private final AssetLibrary library;
    private final ProductCatalog catalog;

    AssetApi(Assets assets, VoiceWorker worker, AssetLibrary library, ProductCatalog catalog) {
        this.assets = assets;
        this.worker = worker;
        this.library = library;
        this.catalog = catalog;
    }

    @GetMapping("/status")
    Status status() {
        String storage;
        try {
            storage = assets.storageReady() ? "ready" : "unavailable";
        } catch (DataAccessException error) {
            storage = "unavailable";
        }
        return new Status(storage, worker.status());
    }

    @GetMapping("/assets")
    SearchResults search(@RequestParam(defaultValue = "") String q, @RequestParam(defaultValue = "false") boolean deleted) {
        if (q.length() > 320 || q.codePoints().anyMatch(Character::isISOControl)) {
            throw new ApiFailure(422, "invalid_search", "Enter a shorter asset name without control characters.");
        }
        return new SearchResults(assets.search(q, deleted));
    }

    @GetMapping("/assets/{id}")
    Detail detail(@PathVariable UUID id, @RequestParam(defaultValue = "false") boolean includeDeleted) {
        var asset = assets.find(id, includeDeleted);
        return new Detail(asset.id(), asset.name(), asset.category(), asset.displayName(), asset.hasImage(), assets.warranty(id), assets.serviceHistory(id), library.detail(id),
                asset.catalogProductId(), asset.defaultImage());
    }

    @GetMapping("/product-catalog")
    JsonNode productCatalog() {
        return catalog.contents;
    }

    @PostMapping(path = "/confirmations", consumes = "application/json")
    JsonNode confirm(@RequestBody Assets.Confirmation confirmation, HttpServletRequest request) {
        requireSameOrigin(request);
        return assets.confirm(confirmation);
    }

    static void requireSameOrigin(HttpServletRequest request) {
        String origin = request.getHeader("Origin");
        String host = request.getHeader("Host");
        String site = request.getHeader("Sec-Fetch-Site");
        if ("cross-site".equals(site) || "same-site".equals(site)
                || (origin != null && !origin.equals("https://" + host) && !origin.equals("http://" + host))) {
            throw new ApiFailure(403, "cross_origin", "Open the OwnWise demo directly to save an asset.");
        }
    }

}
