package ainpc.service;

import ainpc.model.NPCDecision;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.embedding.EmbeddingModel;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;

@Service
public class LongTermMemory {
    private static final Logger LOG = LoggerFactory.getLogger(LongTermMemory.class);
    private static final String COLLECTION = "http://127.0.0.1:16333/collections/ravenwood_v1";
    private final ObjectMapper json = new ObjectMapper();
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(2)).build();
    private final EmbeddingModel embeddings;
    private final String village;
    private volatile boolean initialized;

    public LongTermMemory(ObjectProvider<EmbeddingModel> models) {
        embeddings = models.getIfAvailable();
        Path directory = Path.of(System.getenv().getOrDefault("NPC_DATA_DIR", ".npc-data"));
        // Moving a save changes its Qdrant namespace.
        village = id(directory.toAbsolutePath().normalize().toString());
    }

    private static String id(String key) {
        return UUID.nameUUIDFromBytes(key.getBytes(StandardCharsets.UTF_8)).toString();
    }

    public void save(String role, String input, NPCDecision decision, long sequence) {
        if (embeddings == null)
            return;
        String text = input.matches("(?is)^\\s*(remember|\u8bb0\u4f4f)\\s*[:\uff1a].+")
                ? input.replaceFirst("(?is)^\\s*(remember|\u8bb0\u4f4f)\\s*[:\uff1a]\\s*", "")
                : "Player: " + input + "\n" + role + ": " + decision.dialogue();
        bounded(() -> {
            initialize();
            var payload = Map.of("village", village, "role", role, "text", text, "sequence", sequence);
            // Re-indexing the same event should overwrite its previous point.
            var point = Map.of("id", id(village + role + sequence), "vector", embeddings.embed(text), "payload",
                    payload);
            request("PUT", "/points?wait=true", Map.of("points", List.of(point)));
            LOG.info("Qdrant saved {} turn {}", role, sequence);
            return true;
        }, false);
    }

    public List<String> recall(String role, String query) {
        if (embeddings == null)
            return List.of();
        return bounded(() -> {
            initialize();
            // Filter before ranking so other NPCs cannot take any of the three slots.
            var filter = Map.of("must", List.of(
                    Map.of("key", "village", "match", Map.of("value", village)),
                    Map.of("key", "role", "match", Map.of("value", role))));
            var results = request("POST", "/points/query", Map.of("query", embeddings.embed(query),
                    "filter", filter, "limit", 3, "score_threshold", 0.25, "with_payload", true));
            List<String> facts = new ArrayList<>();
            for (var point : results.path("result").path("points")) {
                facts.add(point.path("payload").path("text").asText());
            }
            LOG.info("Qdrant retrieved {} memories for {}", facts.size(), role);
            return facts;
        }, List.of());
    }

    /** Workers share this collection. Only one should create it. */
    private synchronized void initialize() throws Exception {
        if (initialized)
            return;
        if (!request("GET", "/exists", null).path("result").path("exists").asBoolean()) {
            request("PUT", "", Map.of("vectors", Map.of("size", 1536, "distance", "Cosine")));
        }
        initialized = true;
    }

    private JsonNode request(String method, String path, Object body) throws Exception {
        var builder = HttpRequest.newBuilder(URI.create(COLLECTION + path)).timeout(Duration.ofSeconds(3));
        if (body != null) {
            builder.header("Content-Type", "application/json")
                    .method(method, HttpRequest.BodyPublishers.ofByteArray(json.writeValueAsBytes(body)));
        }
        var response = http.send(builder.build(), HttpResponse.BodyHandlers.ofByteArray());
        if (response.statusCode() != 200)
            throw new java.io.IOException("Qdrant HTTP " + response.statusCode());
        return json.readTree(response.body());
    }

    /** The deadline covers both embedding and Qdrant access. */
    private <T> T bounded(java.util.concurrent.Callable<T> operation, T fallback) {
        var task = new FutureTask<>(operation);
        Thread.startVirtualThread(task);
        try {
            return task.get(8, TimeUnit.SECONDS);
        } catch (Exception error) {
            task.cancel(true);
            if (error instanceof InterruptedException)
                Thread.currentThread().interrupt();
            Throwable cause = error.getCause() == null ? error : error.getCause();
            LOG.warn("Long-term memory unavailable ({})", cause.getClass().getSimpleName());
            return fallback;
        }
    }
}
