package ainpc.ui;

import ainpc.message.GameCommand;
import ainpc.model.GameEvent;
import ainpc.model.NPCDecision;
import ainpc.model.NPCState;
import akka.actor.typed.ActorRef;
import akka.actor.typed.Scheduler;
import akka.actor.typed.javadsl.AskPattern;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;

public record WebUI(ActorRef<GameCommand> manager, Scheduler scheduler) {
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final Duration TIMEOUT = Duration.ofSeconds(60);

    public void run() throws Exception {
        int port = Integer.parseInt(System.getenv().getOrDefault("NPC_WEB_PORT", "8080"));
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", port), 16);
        try (var executor = Executors.newVirtualThreadPerTaskExecutor();
                var page = WebUI.class.getResourceAsStream("/village.html")) {
            byte[] html = page.readAllBytes();
            server.setExecutor(executor);
            server.createContext("/", exchange -> {
                try (exchange) {
                    try {
                        route(exchange, html);
                    } catch (Exception failure) {
                        if (exchange.getResponseCode() == -1) {
                            exchange.sendResponseHeaders(503, -1);
                        }
                    }
                }
            });
            server.start();
            System.out.println("Ravenwood Village http://127.0.0.1:" + server.getAddress().getPort());
            try {
                new CountDownLatch(1).await();
            } finally {
                server.stop(0);
            }
        }
    }

    private void route(HttpExchange exchange, byte[] html) throws Exception {
        String path = exchange.getRequestURI().getPath();
        String method = exchange.getRequestMethod();
        String host = "127.0.0.1:" + exchange.getLocalAddress().getPort();
        if (!host.equals(exchange.getRequestHeaders().getFirst("Host"))) {
            exchange.sendResponseHeaders(403, -1);
            return;
        }
        if (path.equals("/") && method.equals("GET")) {
            send(exchange, "text/html", html);
            return;
        }
        if (path.equals("/events") && method.equals("GET")) {
            var view = AskPattern.<GameCommand, ainpc.actor.ActorLog.View>ask(manager,
                    GameCommand.ReadLog::new, Duration.ofSeconds(5), scheduler).toCompletableFuture().get();
            send(exchange, "application/json", JSON.writeValueAsBytes(view));
            return;
        }
        if (path.equals("/village.png") && method.equals("GET")) {
            try (var image = WebUI.class.getResourceAsStream("/village.png")) {
                send(exchange, "image/png", image.readAllBytes());
            }
            return;
        }
        if (!Set.of("/guard", "/merchant", "/villager").contains(path)) {
            exchange.sendResponseHeaders(404, -1);
            return;
        }
        String role = path.substring(1);
        Object reply;
        if (method.equals("GET")) {
            reply = AskPattern.<GameCommand, NPCState>ask(manager,
                    ref -> new GameCommand.Snapshot(role, ref), TIMEOUT, scheduler).toCompletableFuture().get();
        } else if (method.equals("POST")
                && ("http://" + host).equals(exchange.getRequestHeaders().getFirst("Origin"))) {
            // Read one extra byte to detect oversized requests.
            byte[] body = exchange.getRequestBody().readNBytes(4097);
            String input = new String(body, StandardCharsets.UTF_8).strip();
            if (input.isBlank() || body.length > 4096) {
                exchange.sendResponseHeaders(400, -1);
                return;
            }
            reply = AskPattern.<GameCommand, NPCDecision>ask(manager,
                    ref -> new GameCommand.Interact(role, new GameEvent(input), ref),
                    TIMEOUT, scheduler).toCompletableFuture().get();
        } else {
            exchange.sendResponseHeaders(403, -1);
            return;
        }
        send(exchange, "application/json", JSON.writeValueAsBytes(reply));
    }

    private void send(HttpExchange exchange, String type, byte[] data) throws IOException {
        exchange.getResponseHeaders().set("Content-Type", type + "; charset=utf-8");
        exchange.getResponseHeaders().set("Cache-Control", "no-store");
        exchange.sendResponseHeaders(200, data.length);
        exchange.getResponseBody().write(data);
    }
}
