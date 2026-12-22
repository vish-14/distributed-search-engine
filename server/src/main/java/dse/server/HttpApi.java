package dse.server;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import dse.query.QueryParser;
import dse.score.Similarity;
import dse.storage.SearchIndex;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** HTTP front end. Maps URLs to a Backend and exceptions to status codes. */
final class HttpApi implements AutoCloseable {
    static final int MAX_BODY_BYTES = 32 << 20;
    static final int MAX_K = 1000;
    private static final int DEFAULT_K = 10;

    private record Reply(int status, String contentType, String body) {
        static Reply json(int status, Object value) {
            return new Reply(status, "application/json", Json.write(value));
        }
    }

    private interface Handler {
        Reply handle(HttpExchange exchange) throws IOException;
    }

    private static final class HttpError extends IOException {
        private static final long serialVersionUID = 1;
        final int status;

        HttpError(int status, String message) {
            super(message);
            this.status = status;
        }
    }

    private final HttpServer server;
    private final ExecutorService threads = Executors.newVirtualThreadPerTaskExecutor();
    private final Backend backend;

    /** The public API, for a single node or a coordinator. Port 0 picks a free one. */
    HttpApi(Backend backend, InetSocketAddress address) throws IOException {
        this.backend = backend;
        this.server = HttpServer.create(address, 0);
        server.setExecutor(threads);
        route("/", this::page);
        route("/search", this::search);
        route("/documents", this::documents);
        route("/health", this::health);
        route("/stats", exchange -> {
            require(exchange, "GET", "/stats");
            return Reply.json(200, backend.stats());
        });
    }

    /** The public API plus the two endpoints a coordinator calls. */
    static HttpApi forShard(SearchIndex index, InetSocketAddress address) throws IOException {
        HttpApi api = new HttpApi(new LocalBackend(index), address);
        api.route("/shard/stats", exchange -> {
            require(exchange, "POST", "/shard/stats");
            Set<String> terms = new HashSet<>();
            for (Object term : Wire.list(Wire.field(body(exchange), "terms"))) terms.add(Wire.string(term));
            return Reply.json(200, Wire.toJson(index.collectionStats(terms)));
        });
        api.route("/shard/search", exchange -> {
            require(exchange, "POST", "/shard/search");
            Object request = body(exchange);
            return Reply.json(200, Wire.toJson(index.search(
                    QueryParser.parse(Wire.string(Wire.field(request, "q"))),
                    checkK(Wire.number(Wire.field(request, "k"))), Similarity.BM25,
                    Wire.collectionStats(Wire.field(request, "stats")))));
        });
        return api;
    }

    void start() {
        server.start();
    }

    int port() {
        return server.getAddress().getPort();
    }

    @Override public void close() {
        server.stop(0);
        threads.close();
    }

    private Reply search(HttpExchange exchange) throws IOException {
        require(exchange, "GET", "/search");
        Map<String, String> parameters = parameters(exchange);
        String query = parameters.get("q");
        if (query == null) throw new IllegalArgumentException("missing parameter: q");
        int k = DEFAULT_K;
        if (parameters.containsKey("k")) {
            try {
                k = checkK(Long.parseLong(parameters.get("k")));
            } catch (NumberFormatException e) {
                throw new IllegalArgumentException("k must be a number");
            }
        }
        long start = System.nanoTime();
        Backend.SearchResponse response = backend.search(query, k);
        Map<String, Object> json = new HashMap<>(Wire.toJson(response.result()));
        json.put("tookMs", (System.nanoTime() - start) / 1e6);
        json.put("partial", !response.failedShards().isEmpty());
        json.put("failedShards", response.failedShards());
        return Reply.json(200, json);
    }

    private static int checkK(long k) {
        if (k < 1 || k > MAX_K) throw new IllegalArgumentException("k must be between 1 and " + MAX_K);
        return (int) k;
    }

    private Reply documents(HttpExchange exchange) throws IOException {
        // The raw path, so that an id may itself contain an encoded slash.
        String path = exchange.getRequestURI().getRawPath();
        if (path.equals("/documents")) {
            require(exchange, "POST", path);
            var documents = Wire.documents(body(exchange));
            backend.add(documents);
            return Reply.json(200, Map.of("indexed", documents.size()));
        }
        require(exchange, "DELETE", path);
        String id = path.substring("/documents/".length()).replace("+", "%2B");  // "+" is literal in a path
        backend.delete(URLDecoder.decode(id, StandardCharsets.UTF_8));
        return Reply.json(200, Map.of("deleted", true));
    }

    private Reply health(HttpExchange exchange) throws IOException {
        require(exchange, "GET", "/health");
        String status = backend.health();
        return Reply.json(status.equals("down") ? 503 : 200, Map.of("status", status));
    }

    private Reply page(HttpExchange exchange) throws IOException {
        require(exchange, "GET", "/");
        String query = parameters(exchange).getOrDefault("q", "");
        String results = "";
        int status = 200;
        if (!query.isBlank()) {
            try {
                long start = System.nanoTime();
                Backend.SearchResponse response = backend.search(query, DEFAULT_K);
                results = ResultsPage.results(response, (System.nanoTime() - start) / 1e6);
            } catch (IllegalArgumentException e) {
                status = 400;
                results = ResultsPage.message(e.getMessage());
            } catch (Backend.UnavailableException e) {
                status = 503;
                results = ResultsPage.message(e.getMessage());
            }
        }
        return new Reply(status, "text/html; charset=utf-8", ResultsPage.html(query, results));
    }

    // ---- plumbing ----

    private void route(String path, Handler handler) {
        server.createContext(path, exchange -> {
            try (exchange) {
                Reply reply;
                try {
                    reply = handler.handle(exchange);
                } catch (IllegalArgumentException e) {
                    reply = Reply.json(400, Map.of("error", String.valueOf(e.getMessage())));
                } catch (HttpError e) {
                    reply = Reply.json(e.status, Map.of("error", e.getMessage()));
                } catch (Backend.UnavailableException e) {
                    reply = Reply.json(503, Map.of("error", e.getMessage()));
                } catch (IOException | RuntimeException e) {
                    System.getLogger(HttpApi.class.getName()).log(System.Logger.Level.ERROR, "request failed", e);
                    reply = Reply.json(500, Map.of("error", "internal error"));
                }
                byte[] bytes = reply.body().getBytes(StandardCharsets.UTF_8);
                exchange.getResponseHeaders().set("Content-Type", reply.contentType());
                exchange.sendResponseHeaders(reply.status(), bytes.length);
                exchange.getResponseBody().write(bytes);
            }
        });
    }

    /** HttpServer matches paths by prefix, so "/searchx" would reach "/search" without this. */
    private static void require(HttpExchange exchange, String method, String path) throws HttpError {
        if (!exchange.getRequestURI().getRawPath().equals(path)) throw new HttpError(404, "not found");
        if (!exchange.getRequestMethod().equals(method)) throw new HttpError(405, "use " + method);
    }

    private static Object body(HttpExchange exchange) throws IOException {
        byte[] bytes = exchange.getRequestBody().readNBytes(MAX_BODY_BYTES + 1);
        if (bytes.length > MAX_BODY_BYTES) throw new HttpError(413, "body is larger than " + MAX_BODY_BYTES + " bytes");
        return Json.parse(new String(bytes, StandardCharsets.UTF_8));
    }

    private static Map<String, String> parameters(HttpExchange exchange) {
        Map<String, String> out = new HashMap<>();
        String raw = exchange.getRequestURI().getRawQuery();
        if (raw == null) return out;
        for (String pair : raw.split("&")) {
            String[] nameAndValue = pair.split("=", 2);
            out.put(URLDecoder.decode(nameAndValue[0], StandardCharsets.UTF_8),
                    nameAndValue.length < 2 ? "" : URLDecoder.decode(nameAndValue[1], StandardCharsets.UTF_8));
        }
        return out;
    }
}
