package adris.altoclef.ui.gui.mc;

import io.netty.handler.codec.http.DefaultFullHttpRequest;
import io.netty.handler.codec.http.HttpHeaderNames;
import io.netty.handler.codec.http.HttpMethod;
import io.netty.handler.codec.http.HttpVersion;
import org.junit.Test;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.Assert.*;

public class McpServerTest {
    private static final String CALL = """
            {"jsonrpc":"2.0","id":1,"method":"tools/call","params":{"name":"status"}}
            """;

    @Test
    public void realLoopbackRequestsRequireTheCurrentCapabilityAndRejectBrowsers() throws Exception {
        AtomicInteger calls = new AtomicInteger();
        McpServer.Handler tools = (name, args, connected) -> Map.of("calls", calls.incrementAndGet());
        try (var client = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).proxy(HttpClient.Builder.NO_PROXY).build()) {
            String path;
            try (var server = new McpServer(tools)) {
                URI endpoint = URI.create(server.endpoint());
                path = endpoint.getRawPath();
                assertEquals("127.0.0.1", endpoint.getHost());
                assertTrue(path.matches("/mcp/[A-Za-z0-9_-]{43}"));
                assertEquals(405, send(client, endpoint, null, null));
                assertEquals(404, send(client, endpoint.resolve("/mcp/wrong"), CALL, null));
                assertEquals(403, send(client, endpoint, CALL, "https://example.org"));
                assertEquals(413, send(client, endpoint, "x".repeat(17 * 1024), null));
                assertEquals(200, send(client, endpoint, CALL, null));
            }
            try (var other = new McpServer(tools)) {
                URI next = URI.create(other.endpoint());
                assertFalse(path.equals(next.getRawPath()));
                assertEquals(404, send(client, next.resolve(path), CALL, null));
            }
            assertEquals(1, calls.get());
        }
    }

    private static int send(HttpClient client, URI uri, String body, String origin) throws Exception {
        var request = HttpRequest.newBuilder(uri).timeout(Duration.ofSeconds(5))
                .header("Content-Type", "application/json").header("Accept", "application/json, text/event-stream");
        if (body != null) request.POST(HttpRequest.BodyPublishers.ofString(body));
        if (origin != null) request.header("Origin", origin);
        return client.send(request.build(), HttpResponse.BodyHandlers.discarding()).statusCode();
    }

    @Test
    public void hostMustBeOneLiteralLoopbackAuthorityAndPathMustBeExact() {
        var req = new DefaultFullHttpRequest(HttpVersion.HTTP_1_1, HttpMethod.POST, "/mcp/key");
        try {
            req.headers().set(HttpHeaderNames.CONTENT_TYPE, "application/json; charset=utf-8")
                    .set(HttpHeaderNames.HOST, "example.org:8000");
            assertEquals(403, McpServer.check(req, 8000, "/mcp/key"));
            req.headers().set(HttpHeaderNames.HOST, "127.0.0.1:8000");
            assertEquals(200, McpServer.check(req, 8000, "/mcp/key"));
            assertEquals(403, McpServer.check(req, 9000, "/mcp/key"));
            req.setUri("/mcp/key?extra");
            assertEquals(404, McpServer.check(req, 8000, "/mcp/key"));
            req.setUri("/mcp/key");
            req.headers().add(HttpHeaderNames.HOST, "127.0.0.1:8000");
            assertEquals(403, McpServer.check(req, 8000, "/mcp/key"));
        } finally {
            req.release();
        }
    }
}
