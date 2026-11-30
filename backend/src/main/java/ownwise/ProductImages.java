package ownwise;

import com.fasterxml.jackson.databind.JsonNode;
import com.drew.imaging.ImageMetadataReader;
import com.drew.imaging.ImageProcessingException;
import com.drew.metadata.exif.ExifIFD0Directory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

import javax.imageio.ImageIO;
import javax.imageio.stream.MemoryCacheImageInputStream;
import java.awt.Color;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.awt.geom.AffineTransform;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.Base64;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;

@Component
class ProductImages {
    static final int MAX_BYTES = 5 * 1024 * 1024;
    private static final Set<String> TYPES = Set.of("image/jpeg", "image/png", "image/webp");
    private final JdbcClient db;

    ProductImages(JdbcClient db) { this.db = db; }

    byte[] normalize(byte[] bytes, String type) {
        if (bytes.length == 0 || bytes.length > MAX_BYTES)
            throw new ApiFailure(413, "image_size", "Choose an image up to 5 MB.");
        if (type == null || !TYPES.contains(type))
            throw invalid();
        try (var input = new MemoryCacheImageInputStream(new ByteArrayInputStream(bytes))) {
            var readers = ImageIO.getImageReaders(input);
            if (!readers.hasNext()) throw invalid();
            var reader = readers.next();
            try {
                String format = reader.getFormatName().toLowerCase(Locale.ROOT);
                if (!Set.of("jpeg", "jpg", "png", "webp").contains(format)) throw invalid();
                reader.setInput(input, true, true);
                int width = reader.getWidth(0), height = reader.getHeight(0);
                if (width < 1 || height < 1) throw invalid();
                var parameters = reader.getDefaultReadParam();
                int sample = Math.max(1, (int) Math.ceil(Math.max(width, height) / 2000.0));
                parameters.setSourceSubsampling(sample, sample, 0, 0);
                var source = reader.read(0, parameters);
                int orientation = orientation(bytes);
                int sourceWidth = source.getWidth(), sourceHeight = source.getHeight();
                width = orientation >= 5 ? sourceHeight : sourceWidth;
                height = orientation >= 5 ? sourceWidth : sourceHeight;
                double scale = Math.min(1, 1600.0 / Math.max(width, height));
                var image = new BufferedImage(Math.max(1, (int) (width * scale)),
                        Math.max(1, (int) (height * scale)), BufferedImage.TYPE_INT_RGB);
                var graphics = image.createGraphics();
                try {
                    graphics.setColor(Color.WHITE);
                    graphics.fillRect(0, 0, image.getWidth(), image.getHeight());
                    graphics.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC);
                    graphics.scale((double) image.getWidth() / width, (double) image.getHeight() / height);
                    AffineTransform transform = switch (orientation) {
                        case 2 -> new AffineTransform(-1, 0, 0, 1, sourceWidth, 0);
                        case 3 -> new AffineTransform(-1, 0, 0, -1, sourceWidth, sourceHeight);
                        case 4 -> new AffineTransform(1, 0, 0, -1, 0, sourceHeight);
                        case 5 -> new AffineTransform(0, 1, 1, 0, 0, 0);
                        case 6 -> new AffineTransform(0, 1, -1, 0, sourceHeight, 0);
                        case 7 -> new AffineTransform(0, -1, -1, 0, sourceHeight, sourceWidth);
                        case 8 -> new AffineTransform(0, -1, 1, 0, 0, sourceWidth);
                        default -> new AffineTransform();
                    };
                    graphics.drawImage(source, transform, null);
                } finally { graphics.dispose(); }
                var output = new ByteArrayOutputStream();
                if (!ImageIO.write(image, "jpeg", output) || output.size() > MAX_BYTES) throw invalid();
                return output.toByteArray();
            } finally { reader.dispose(); }
        } catch (IOException | IllegalArgumentException error) { throw invalid(); }
    }

    private static int orientation(byte[] bytes) {
        try {
            var directory = ImageMetadataReader.readMetadata(new ByteArrayInputStream(bytes))
                    .getFirstDirectoryOfType(ExifIFD0Directory.class);
            Integer value = directory == null ? null : directory.getInteger(ExifIFD0Directory.TAG_ORIENTATION);
            return value != null && value >= 1 && value <= 8 ? value : 1;
        } catch (ImageProcessingException | IOException error) {
            return 1;
        }
    }

    byte[] prepare(JsonNode value) {
        if (value == null || value.isNull()) return null;
        if (!value.isTextual() || value.asText().length() > 7 * 1024 * 1024) throw invalid();
        String data = value.asText();
        int separator = data.indexOf(";base64,");
        if (separator < 0 || !data.startsWith("data:")) throw invalid();
        try {
            return normalize(Base64.getDecoder().decode(data.substring(separator + 8)), data.substring(5, separator));
        } catch (IllegalArgumentException error) { throw invalid(); }
    }

    void save(UUID asset, boolean changed, byte[] content) {
        if (!changed) return;
        if (content == null) {
            db.sql("DELETE FROM asset_image WHERE asset_id = :id").param("id", asset).update();
        } else {
            db.sql("""
                    INSERT INTO asset_image(asset_id, content) VALUES (:id, :content)
                    ON CONFLICT(asset_id) DO UPDATE SET content = EXCLUDED.content
                    """).param("id", asset).param("content", content).update();
        }
    }

    byte[] load(UUID asset) {
        return db.sql("SELECT content FROM asset_image WHERE asset_id = :id").param("id", asset)
                .query((row, index) -> row.getBytes("content")).optional()
                .orElseThrow(() -> new ApiFailure(404, "image_missing", "No product photo is saved."));
    }

    private static ApiFailure invalid() {
        return new ApiFailure(422, "invalid_image", "Choose a valid JPEG, PNG or WebP image.");
    }
}
