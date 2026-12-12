package adris.altoclef.ui.gui.mc;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.junit.Test;

import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.Assert.*;

public class McpProtocolTest {
    private static final McpProtocol.Headers LEGACY = new McpProtocol.Headers(null, null, null);
    private static final String META = """
            "_meta":{"io.modelcontextprotocol/protocolVersion":"2026-07-28","io.modelcontextprotocol/clientCapabilities":{}}
            """.strip();
    private final AtomicInteger calls = new AtomicInteger();
    private final McpProtocol.Tools tools = (name, args) -> {
        calls.incrementAndGet();
        return Map.of("received", name);
    };

    private static JsonObject read(McpProtocol.Reply reply) {
        return JsonParser.parseString(reply.body()).getAsJsonObject();
    }

    private McpProtocol.Reply call(String method, String params, McpProtocol.Headers headers) throws InterruptedException {
        return McpProtocol.handle("""
                {"jsonrpc":"2.0","id":"req-1","method":"%s","params":{%s}}
                """.formatted(method, params), headers, tools);
    }

    @Test
    public void legacyHandshakeAndToolList() throws Exception {
        for (String version : new String[]{"2025-03-26", "2025-06-18", "2025-11-25"}) {
            var response = call("initialize", "\"protocolVersion\":\"" + version + "\"", LEGACY);
            assertEquals(200, response.status());
            assertEquals("req-1", read(response).get("id").getAsString());
            var result = read(response).getAsJsonObject("result");
            assertEquals(version, result.get("protocolVersion").getAsString());
            assertTrue(result.getAsJsonObject("capabilities").has("tools"));
        }
        var notification = McpProtocol.handle("""
                {"jsonrpc":"2.0","method":"notifications/initialized"}
                """, LEGACY, tools);
        assertEquals(202, notification.status());
        assertEquals("", notification.body());
        var list = read(call("tools/list", "", LEGACY)).getAsJsonObject("result").getAsJsonArray("tools");
        assertEquals(6, list.size());
        assertEquals("worldSession", list.get(3).getAsJsonObject().getAsJsonObject("inputSchema")
                .getAsJsonArray("required").get(0).getAsString());
        assertEquals(0, calls.get());
    }

    @Test
    public void modernRequestsNeedMatchingMetadataAndCanSkipDiscovery() throws Exception {
        var headers = new McpProtocol.Headers("2026-07-28", "tools/call", "status");
        var params = META + ",\"name\":\"status\"";
        var result = read(call("tools/call", params, headers)).getAsJsonObject("result");
        assertEquals("complete", result.get("resultType").getAsString());
        assertTrue(result.getAsJsonArray("content").get(0).getAsJsonObject().get("text").getAsString().contains("status"));
        var mismatch = call("tools/call", META + ",\"name\":\"inventory\"", headers);
        assertEquals(400, mismatch.status());
        assertEquals(-32020, read(mismatch).getAsJsonObject("error").get("code").getAsInt());
        assertEquals(400, call("tools/call", "\"name\":\"status\"", headers).status());
        var discovery = call("server/discover", META, new McpProtocol.Headers("2026-07-28", "server/discover", null));
        assertTrue(read(discovery).getAsJsonObject("result").has("supportedVersions"));
        assertEquals(1, calls.get());
    }

    @Test
    public void rejectMalformedCallsBeforeTheGameCanAct() throws Exception {
        assertEquals(400, McpProtocol.handle("{", LEGACY, tools).status());
        assertEquals(400, McpProtocol.handle("[]", LEGACY, tools).status());
        assertEquals(202, McpProtocol.handle("""
                {"jsonrpc":"2.0","method":"tools/call","params":{"name":"run_command","arguments":{"worldSession":"w","command":"stop"}}}
                """, LEGACY, tools).status());
        assertEquals(-32602, read(call("tools/call", "\"name\":\"shell\"", LEGACY)).getAsJsonObject("error").get("code").getAsInt());
        for (String params : new String[]{
                "\"name\":\"run_command\",\"arguments\":{\"command\":\"stop\"}",
                "\"name\":\"run_command\",\"arguments\":{\"command\":\"stop\",\"worldSession\":\"w\",\"approve\":true}",
                "\"name\":\"set_profile\",\"arguments\":{\"worldSession\":\"w\",\"name\":\"unknown\"}",
                "\"name\":\"wait_events\",\"arguments\":{\"after\":-1}",
                "\"name\":\"wait_events\",\"arguments\":{\"after\":0,\"timeoutSeconds\":300}",
                "\"name\":\"status\",\"arguments\":[]"
        }) {
            assertTrue(read(call("tools/call", params, LEGACY)).getAsJsonObject("result").get("isError").getAsBoolean());
        }
        assertEquals(0, calls.get());
    }
}
