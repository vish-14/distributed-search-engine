package dse.server;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dse.storage.SearchIndex;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpRequest.BodyPublishers;
import java.net.http.HttpResponse;
import java.net.http.HttpResponse.BodyHandlers;
import java.nio.file.Path;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class HttpApiTest {
    @TempDir Path dir;
    private final HttpClient http = HttpClient.newHttpClient();
    private SearchIndex index;
    private HttpApi api;

    @BeforeEach void start() throws IOException {
        index = SearchIndex.open(dir, SearchIndex.Options.DEFAULT);
        api = HttpApi.forShard(index, new InetSocketAddress("127.0.0.1", 0));
        api.start();
    }

    @AfterEach void stop() throws IOException {
        http.close();
        api.close();
        index.close();
    }

    private HttpResponse<String> send(String method, String path, String body) throws Exception {
        return http.send(HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + api.port() + path))
                .method(method, BodyPublishers.ofString(body)).build(), BodyHandlers.ofString());
    }

    private long hits(String query) throws Exception {
        return Wire.searchResult(Json.parse(send("GET", "/search?q=" + query, "").body())).totalHits();
    }

    @Test void addSearchReplaceDelete() throws Exception {
        assertEquals(200, send("POST", "/documents", "{\"id\":\"a/b c+d\",\"title\":\"Hello\",\"body\":\"big world\"}").statusCode());
        assertEquals(200, send("POST", "/documents", "[{\"id\":\"2\",\"body\":\"small world\"},{\"id\":\"3\"}]").statusCode());
        assertEquals(2, hits("world"));
        assertEquals(1, hits("%22big+world%22"));
        assertEquals(200, send("DELETE", "/documents/a%2Fb%20c+d", "").statusCode());
        assertEquals(1, hits("world"));
        assertEquals(2L, Wire.field(Json.parse(send("GET", "/stats", "").body()), "documents"));
        assertEquals("{\"status\":\"ok\"}", send("GET", "/health", "").body());
    }

    @Test void badRequestsGetClearStatusCodes() throws Exception {
        assertEquals(400, send("GET", "/search", "").statusCode());
        assertEquals(400, send("GET", "/search?q=a+AND", "").statusCode());
        assertEquals(400, send("GET", "/search?q=a&k=0", "").statusCode());
        assertEquals(400, send("GET", "/search?q=a&k=1001", "").statusCode());
        assertEquals(400, send("GET", "/search?q=a&k=x", "").statusCode());
        assertEquals(400, send("POST", "/documents", "{oops").statusCode());
        assertEquals(400, send("POST", "/documents", "{\"title\":\"no id\"}").statusCode());
        assertEquals(400, send("POST", "/documents", "{\"id\":7}").statusCode());
        assertEquals(405, send("POST", "/search?q=a", "").statusCode());
        assertEquals(404, send("GET", "/nothing", "").statusCode());
        assertEquals(404, send("GET", "/searchx?q=a", "").statusCode());
    }

    @Test void oneInvalidDocumentRejectsTheWholeRequest() throws Exception {
        assertEquals(400, send("POST", "/documents", "[{\"id\":\"1\",\"body\":\"x\"},{\"id\":\"\"}]").statusCode());
        assertEquals(0, hits("x"));
    }

    @Test void pageEscapesDocumentsAndQueries() throws Exception {
        send("POST", "/documents", "{\"id\":\"1\",\"title\":\"<script>alert(1)</script>\",\"body\":\"x\"}");
        String page = send("GET", "/?q=x+%22%3Cb%3E%22", "").body();
        assertTrue(page.contains("&lt;script&gt;"));
        assertFalse(page.contains("<script>") || page.contains("<b>\""));
    }
}
