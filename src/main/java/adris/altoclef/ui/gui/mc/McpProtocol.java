package adris.altoclef.ui.gui.mc;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.google.gson.Strictness;

import java.util.List;
import java.util.Map;

// Stateless Streamable HTTP. Older clients initialize, newer clients declare their version per call.
// Wire names are explicit (the release jar obfuscates fields). No chat or logs are used as tool output.
final class McpProtocol {
    private static final Gson JSON = new GsonBuilder().setStrictness(Strictness.STRICT).serializeNulls().create();
    private static final String MODERN = "2026-07-28";
    private static final String LEGACY = "2025-11-25";
    private static final List<String> VERSIONS = List.of(MODERN, LEGACY, "2025-06-18", "2025-03-26");
    private static final String META = "io.modelcontextprotocol/";
    private static final Map<String, String> INFO = Map.of("name", "soprano", "version", "1.0");
    private static final Map<String, Object> CAPABILITIES = Map.of("tools", Map.of());

    record Headers(String version, String method, String name) {}
    record Reply(int status, String body) {}

    interface Tools {
        Map<String, ?> call(String name, JsonObject args) throws InterruptedException;
    }

    static final class Failure extends RuntimeException {
        Failure(String message) {
            super(message);
        }
    }

    private static final Map<String, Object> SESSION = Map.of("type", "string", "description", "worldSession from status");
    private static final Map<String, Object> NAME = Map.of("type", "string", "maxLength", 32);
    private static final List<Tool> TOOLS = List.of(
            new Tool("status", "Read worldSession, event cursor, player, task, pauses, movement and pending question.",
                    Map.of(), List.of()),
            new Tool("inventory", "Read carried item IDs and counts. Check these before reporting delivery.",
                    Map.of(), List.of()),
            new Tool("commands", "List registered Soprano commands and approval rules, or pass name for usage.",
                    Map.of("name", NAME), List.of()),
            new Tool("run_command", "Run one local command without a prefix, e.g. get diamond 3 iron_pickaxe 1. "
                    + "If pendingApproval, ask the player to review it in AI Mode. Watch from the returned cursor. "
                    + "Only stop, pause or resume when asked. Verify completion.",
                    Map.of("worldSession", SESSION, "command", Map.of("type", "string", "maxLength", 512)),
                    List.of("worldSession", "command")),
            new Tool("set_profile", "Save a movement preset. Speedrunner allows risky jumps and falls. "
                    + "An active user task keeps its existing movement limits.",
                    Map.of("worldSession", SESSION, "name", Map.of("type", "string", "enum",
                            adris.altoclef.ui.gui.model.MovementProfiles.PRESETS.stream().map(p -> p.name()).toList())),
                    List.of("worldSession", "name")),
            new Tool("wait_events", "Wait for events after a cursor. Continue with the returned cursor. "
                    + "If missed, check status and inventory. Report questions and interruptions. Ask before retrying.",
                    Map.of("after", Map.of("type", "integer", "minimum", 0, "maximum", 9007199254740991L),
                           "timeoutSeconds", Map.of("type", "integer", "minimum", 0, "maximum", 25, "default", 20)),
                    List.of("after")));

    private record Tool(String name, String description, Map<String, Map<String, Object>> properties, List<String> required) {
        Map<String, Object> definition() {
            return Map.of("name", name, "description", description, "inputSchema", Map.of(
                    "type", "object", "properties", properties, "required", required, "additionalProperties", false));
        }

        boolean valid(JsonObject args) {
            if (!args.keySet().containsAll(required) || !properties.keySet().containsAll(args.keySet())) return false;
            for (var arg : args.entrySet()) {
                var schema = properties.get(arg.getKey());
                JsonElement value = arg.getValue();
                if (!value.isJsonPrimitive()) return false;
                if ("integer".equals(schema.get("type"))) {
                    if (!value.getAsJsonPrimitive().isNumber() || !value.getAsString().matches("[0-9]{1,16}")
                            || value.getAsLong() > ((Number) schema.get("maximum")).longValue()) return false;
                } else if (!value.getAsJsonPrimitive().isString() || value.getAsString().isBlank()
                        || value.getAsString().length() > (int) schema.getOrDefault("maxLength", 64)
                        || schema.get("enum") instanceof List<?> choices && !choices.contains(value.getAsString())) {
                    return false;
                }
            }
            return true;
        }
    }

    private McpProtocol() {}

    static Reply handle(String body, Headers headers, Tools tools) throws InterruptedException {
        JsonElement parsed;
        try {
            parsed = JSON.fromJson(body, JsonElement.class);
        } catch (JsonParseException | StackOverflowError malformed) {
            return error(400, null, -32700, "Parse error");
        }
        if (parsed == null || !parsed.isJsonObject()) return error(400, null, -32600, "Invalid request");
        JsonObject request = parsed.getAsJsonObject();
        JsonElement id = request.get("id");
        String method = string(request, "method");
        if (!"2.0".equals(string(request, "jsonrpc")) || method == null
                || id != null && (!id.isJsonPrimitive() || id.getAsJsonPrimitive().isBoolean())) {
            return error(400, null, -32600, "Invalid request");
        }
        if (id == null) {
            // A notification must never trigger a side effect, even if its method says tools/call.
            return new Reply(202, "");
        }
        if (request.has("params") && !request.get("params").isJsonObject()) {
            return error(400, id, -32602, "Invalid parameters");
        }
        JsonObject params = request.has("params") ? request.getAsJsonObject("params") : new JsonObject();
        JsonObject meta = params.has("_meta") && params.get("_meta").isJsonObject()
                ? params.getAsJsonObject("_meta") : new JsonObject();
        String version = string(meta, META + "protocolVersion");
        String name = string(params, "name");
        boolean modern = version != null || MODERN.equals(headers.version);
        if (modern && (version == null || !meta.has(META + "clientCapabilities")
                || !meta.get(META + "clientCapabilities").isJsonObject())) {
            return error(400, id, -32602, "Missing request metadata");
        }
        if (modern && (!version.equals(headers.version) || !method.equals(headers.method)
                || "tools/call".equals(method) && (name == null || !name.equals(headers.name)))) {
            return error(400, id, -32020, "Header mismatch");
        }
        if (headers.version != null && !VERSIONS.contains(headers.version)) {
            return reply(400, id, "error", Map.of("code", -32022, "message", "Unsupported protocol version",
                    "data", Map.of("supported", VERSIONS, "requested", headers.version)));
        }
        JsonObject result = new JsonObject();
        switch (method) {
            case "initialize" -> {
                String requested = string(params, "protocolVersion");
                result.addProperty("protocolVersion", requested != null && !MODERN.equals(requested)
                        && VERSIONS.contains(requested) ? requested : LEGACY);
                result.add("capabilities", JSON.toJsonTree(CAPABILITIES));
                result.add("serverInfo", JSON.toJsonTree(INFO));
            }
            case "server/discover" -> {
                result.add("supportedVersions", JSON.toJsonTree(VERSIONS));
                result.add("capabilities", JSON.toJsonTree(CAPABILITIES));
                result.add("_meta", JSON.toJsonTree(Map.of(META + "serverInfo", INFO)));
            }
            case "ping" -> {}
            case "tools/list" -> result.add("tools", JSON.toJsonTree(TOOLS.stream().map(Tool::definition).toList()));
            case "tools/call" -> {
                Tool tool = TOOLS.stream().filter(t -> t.name.equals(name)).findFirst().orElse(null);
                if (tool == null) return error(modern ? 400 : 200, id, -32602, "Unknown tool");
                String text;
                try {
                    JsonElement supplied = params.get("arguments");
                    JsonObject args = supplied == null ? new JsonObject() : supplied.isJsonObject() ? supplied.getAsJsonObject() : null;
                    if (args == null || !tool.valid(args)) throw new Failure("Invalid arguments. Check tools/list.");
                    text = JSON.toJson(tools.call(name, args));
                } catch (Failure failure) {
                    text = failure.getMessage();
                    result.addProperty("isError", true);
                }
                result.add("content", JSON.toJsonTree(List.of(Map.of("type", "text", "text", text))));
            }
            default -> { return error(modern ? 404 : 200, id, -32601, "Method not found"); }
        }
        if (modern) result.addProperty("resultType", "complete");
        return reply(200, id, "result", result);
    }

    private static String string(JsonObject object, String key) {
        JsonElement e = object.get(key);
        return e != null && e.isJsonPrimitive() && e.getAsJsonPrimitive().isString() ? e.getAsString() : null;
    }

    private static Reply error(int status, JsonElement id, int code, String message) {
        return reply(status, id, "error", Map.of("code", code, "message", message));
    }

    private static Reply reply(int status, JsonElement id, String key, Object value) {
        JsonObject out = new JsonObject();
        out.addProperty("jsonrpc", "2.0");
        out.add("id", id);
        out.add(key, JSON.toJsonTree(value));
        return new Reply(status, JSON.toJson(out));
    }
}
