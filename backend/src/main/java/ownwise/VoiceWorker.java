package ownwise;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.UUID;

@Component
class VoiceWorker {
    private final ObjectMapper json;
    private final HttpClient client = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1)
            .connectTimeout(Duration.ofMillis(600)).build();

    VoiceWorker(ObjectMapper json) {
        this.json = json;
    }

    String status() {
        try {
            var response = send(request("/health", Duration.ofSeconds(1)).GET().build());
            if (response.statusCode() != 200) return "unavailable";
            JsonNode health = json.readTree(response.body());
            String speech = health.path("transcription").asText();
            String intent = health.path("interpretation").asText();
            if ("unavailable".equals(speech) || "unavailable".equals(intent)) return "unavailable";
            if ("ready".equals(speech) && "ready".equals(intent)) return "ready";
            if ("loading".equals(speech) || "loading".equals(intent)) return "loading";
        } catch (ApiFailure | IOException error) {
            return "unavailable";
        }
        return "unavailable";
    }

    JsonNode transcribe(byte[] audio, String type) {
        String boundary = UUID.randomUUID().toString();
        String header = "--" + boundary + "\r\nContent-Disposition: form-data; name=\"audio\"; filename=\"clip\"\r\n"
                + "Content-Type: " + type + "\r\n\r\n";
        var body = HttpRequest.BodyPublishers.concat(
                HttpRequest.BodyPublishers.ofByteArray(header.getBytes(StandardCharsets.UTF_8)),
                HttpRequest.BodyPublishers.ofByteArray(audio),
                HttpRequest.BodyPublishers.ofString("\r\n--" + boundary + "--\r\n"));
        return post("/transcribe", "multipart/form-data; boundary=" + boundary, body);
    }

    JsonNode interpret(String text, boolean pending, String previous) {
        String body = json.createObjectNode().put("text", text).put("pendingConfirmation", pending).put("previousRequest", previous == null ? "" : previous).toString();
        return post("/interpret", "application/json", HttpRequest.BodyPublishers.ofString(body));
    }

    JsonNode profile(JsonNode context) {
        String body = json.createObjectNode().put("text", context.toString()).toString();
        return post("/profile", "application/json", HttpRequest.BodyPublishers.ofString(body));
    }

    private JsonNode post(String path, String type, HttpRequest.BodyPublisher body) {
        var response = send(request(path, Duration.ofSeconds(48))
                .header("Content-Type", type).POST(body).build());
        return switch (response.statusCode()) {
            case 200 -> parse(response.body());
            case 413 -> throw new ApiFailure(413, "audio_too_large", "Keep the recording under 5 MiB.");
            case 415 -> throw new ApiFailure(415, "unsupported_audio", "This recording format is unsupported. Use manual entry.");
            case 422 -> throw new ApiFailure(422, "unclear_audio", "Use a clear recording between a moment and 30 seconds long.");
            case 429 -> throw new ApiFailure(429, "voice_busy", "Voice is busy. Try again shortly or add manually.");
            default -> throw unavailable();
        };
    }

    private JsonNode parse(String body) {
        try {
            JsonNode value = json.readTree(body);
            if (value != null && value.isObject()) return value;
        } catch (IOException error) {
            throw unavailable();
        }
        throw unavailable();
    }

    private static HttpRequest.Builder request(String path, Duration timeout) {
        return HttpRequest.newBuilder(URI.create("http://ai:8000" + path)).timeout(timeout);
    }

    private HttpResponse<String> send(HttpRequest request) {
        try {
            return client.send(request, HttpResponse.BodyHandlers.ofString());
        } catch (InterruptedException error) {
            Thread.currentThread().interrupt();
        } catch (IOException error) {
            throw unavailable();
        }
        throw unavailable();
    }

    private static ApiFailure unavailable() {
        return new ApiFailure(503, "voice_unavailable", "Voice is unavailable. Try again shortly or add manually.");
    }
}
