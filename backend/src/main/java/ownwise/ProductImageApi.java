package ownwise;

import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.util.Base64;
import java.util.Map;
import java.util.UUID;

@RestController
@RequestMapping("/api")
class ProductImageApi {
    private final ProductImages images;
    private final Assets assets;

    ProductImageApi(ProductImages images, Assets assets) {
        this.images = images;
        this.assets = assets;
    }

    @PostMapping(path = "/product-images", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    Map<String, String> preview(@RequestParam MultipartFile image, HttpServletRequest request) throws IOException {
        AssetApi.requireSameOrigin(request);
        byte[] normalized = images.normalize(image.getBytes(), image.getContentType());
        return Map.of("dataUrl", "data:image/jpeg;base64," + Base64.getEncoder().encodeToString(normalized));
    }

    @GetMapping("/assets/{id}/image")
    ResponseEntity<byte[]> image(@PathVariable UUID id, @RequestParam(defaultValue = "false") boolean includeDeleted) {
        assets.find(id, includeDeleted);
        return ResponseEntity.ok().contentType(MediaType.IMAGE_JPEG).cacheControl(CacheControl.noStore())
                .header("X-Content-Type-Options", "nosniff").body(images.load(id));
    }
}
