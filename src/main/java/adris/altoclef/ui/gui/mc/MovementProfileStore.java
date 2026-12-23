package adris.altoclef.ui.gui.mc;

import adris.altoclef.ui.gui.facade.Result;
import adris.altoclef.ui.gui.model.MovementProfiles;
import adris.altoclef.ui.gui.model.MovementProfiles.Profile;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.IOException;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

// One file next to settings.txt. Profile names are data, never file names. Read again before each
// edit so a malformed or unreadable file can't silently be replaced with an empty list.
final class MovementProfileStore {

    private final Path path;

    MovementProfileStore(Path path) {
        this.path = path;
    }

    List<Profile> read() throws IOException {
        List<Profile> profiles = new ArrayList<>();
        if (Files.notExists(path)) {
            return profiles;
        }
        try {
            JsonObject root = JsonParser.parseString(Files.readString(path)).getAsJsonObject();
            for (Map.Entry<String, JsonElement> entry : root.entrySet()) {
                String name = entry.getKey();
                Map<String, String> values = new LinkedHashMap<>();
                entry.getValue().getAsJsonObject().entrySet().forEach(e -> values.put(e.getKey(), e.getValue().getAsString()));
                if (MovementProfiles.nameProblem(name) != null || !values.keySet().equals(MovementProfiles.KEYS)) {
                    throw new IOException("Invalid movement profile " + name);
                }
                profiles.add(new Profile(name, "Restore the movement settings saved under this name.", values));
            }
        } catch (RuntimeException ex) {
            throw new IOException("Cannot read movement profiles", ex);
        }
        return profiles;
    }

    Result save(String name, Map<String, String> values, boolean replace) throws IOException {
        String problem = MovementProfiles.nameProblem(name);
        if (problem != null || !values.keySet().equals(MovementProfiles.KEYS)) {
            return Result.fail(problem != null ? problem : "Some movement settings are missing.");
        }
        List<Profile> profiles = read();
        boolean exists = profiles.removeIf(p -> p.name().equalsIgnoreCase(name));
        if (exists && !replace) {
            return Result.fail("That profile already exists. Choose another name or replace it.");
        }
        profiles.add(new Profile(name, "", values));
        write(profiles);
        return Result.ok("Saved movement profile " + name);
    }

    Result delete(String name) throws IOException {
        List<Profile> profiles = read();
        if (!profiles.removeIf(p -> p.name().equals(name))) {
            return Result.fail("That profile no longer exists.");
        }
        write(profiles);
        return Result.ok("Deleted movement profile " + name);
    }

    private void write(List<Profile> profiles) throws IOException {
        JsonObject root = new JsonObject();
        for (Profile profile : profiles) {
            JsonObject obj = new JsonObject();
            profile.values().forEach(obj::addProperty);
            root.add(profile.name(), obj);
        }
        Files.createDirectories(path.getParent());
        Path tmp = Files.createTempFile(path.getParent(), "movement-profiles-", ".tmp");
        try {
            Files.writeString(tmp, new GsonBuilder().setPrettyPrinting().create().toJson(root));
            try {
                Files.move(tmp, path, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            } catch (AtomicMoveNotSupportedException e) {
                Files.move(tmp, path, StandardCopyOption.REPLACE_EXISTING);
            }
        } finally {
            Files.deleteIfExists(tmp);
        }
    }
}
