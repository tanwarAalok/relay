package com.relay.engine;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * A tiny stand-in for the external services, on the JDK's built-in HTTP server. Like the real
 * mock world it replays the stored response for a repeated Idempotency-Key, and it records every
 * request so tests can count real side effects. {@link #failNext} injects 503s.
 */
public class FakeWorld implements AutoCloseable {

    public record Request(String method, String path, String idempotencyKey, String body, boolean replayed) {
    }

    private final HttpServer server;
    private final List<Request> requests = new CopyOnWriteArrayList<>();
    private final Map<String, String> replayCache = new ConcurrentHashMap<>();
    private final AtomicInteger failuresToInject = new AtomicInteger();
    private final AtomicInteger ids = new AtomicInteger();

    public FakeWorld() {
        try {
            server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
        server.createContext("/", this::handle);
        server.start();
    }

    public String url() {
        return "http://127.0.0.1:" + server.getAddress().getPort();
    }

    public void failNext(int count) {
        failuresToInject.set(count);
    }

    public List<Request> requests() {
        return List.copyOf(requests);
    }

    /** Requests that actually did something (not idempotent replays). */
    public List<Request> effects(String path) {
        return requests.stream().filter(r -> r.path().equals(path) && !r.replayed()).toList();
    }

    /** Sends a request as if from an earlier worker, e.g. one that died before recording the result. */
    public void send(String path, String idempotencyKey) {
        try (var client = HttpClient.newHttpClient()) {
            client.send(HttpRequest.newBuilder(URI.create(url() + path))
                            .header("Idempotency-Key", idempotencyKey)
                            .POST(HttpRequest.BodyPublishers.ofString("{}")).build(),
                    HttpResponse.BodyHandlers.discarding());
        } catch (IOException e) {
            throw new IllegalStateException(e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }

    public void reset() {
        requests.clear();
        replayCache.clear();
        failuresToInject.set(0);
    }

    private void handle(HttpExchange exchange) throws IOException {
        String method = exchange.getRequestMethod();
        String path = exchange.getRequestURI().getRawPath(); // raw: tests check what was encoded
        String key = exchange.getRequestHeaders().getFirst("Idempotency-Key");
        String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);

        if (failuresToInject.getAndUpdate(n -> Math.max(0, n - 1)) > 0) {
            requests.add(new Request(method, path, key, body, false));
            respond(exchange, 503, "{\"error\": {\"message\": \"injected failure\"}}");
            return;
        }
        String stored = key == null ? null : replayCache.get(key);
        if (stored != null) {
            requests.add(new Request(method, path, key, body, true));
            respond(exchange, 200, stored);
            return;
        }
        requests.add(new Request(method, path, key, body, false));
        String response = switch (path) {
            case "/email/send", "/chat/message" ->
                    "{\"delivered\": true, \"notification_id\": \"n_" + ids.incrementAndGet() + "\"}";
            case "/orders/ord_2001" -> "{\"order_id\": \"ord_2001\", \"status\": \"processing\"}";
            case "/shipments" -> "{\"shipment_id\": \"shp_" + ids.incrementAndGet() + "\", \"status\": \"created\"}";
            default -> path.matches("/orders/[^/]+/(refund|replacement)")
                    ? "{\"status\": \"done\", \"reference_id\": \"ref_" + ids.incrementAndGet() + "\"}"
                    : null;
        };
        if (response == null) {
            respond(exchange, 404, "{\"error\": {\"message\": \"Unknown path " + path + "\"}}");
            return;
        }
        if (key != null) {
            replayCache.put(key, response);
        }
        respond(exchange, 200, response);
    }

    private static void respond(HttpExchange exchange, int status, String body) throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().set("Content-Type", "application/json");
        exchange.sendResponseHeaders(status, bytes.length);
        exchange.getResponseBody().write(bytes);
        exchange.close();
    }

    @Override
    public void close() {
        server.stop(0);
    }
}
