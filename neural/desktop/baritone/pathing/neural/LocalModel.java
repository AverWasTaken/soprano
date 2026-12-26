/*
 * Soprano movement laboratory, LGPL-3.0-or-later.
 */
package baritone.pathing.neural;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;
import java.util.zip.ZipFile;

/** Read only the network data. No game or mod classes are loaded into the lab. */
enum LocalModel {
    WALK("Distilled", "Cadence-1.bin"),
    FLIGHT("Flight", "Cadence-1-Flight.bin"),
    APPROACH("Approach", "Cadence-1-Approach.bin");

    private final String filename, entry;

    LocalModel(String name,String embedded) {
        filename="Cadence-1-"+name+".bin";
        entry="assets/soprano/cadence/"+embedded;
    }

    private Path mod(Path home) throws IOException {
        Path folder=home.resolve("mods");
        if (!Files.isDirectory(folder)) return null;
        try (var files=Files.list(folder)) {
            return files.filter(f->{
                String name=f.getFileName().toString().toLowerCase(Locale.ROOT);
                return name.endsWith(".jar") && name.startsWith("soprano") && Files.isRegularFile(f);
            }).sorted().filter(this::contains).findFirst().orElse(null);
        }
    }

    private boolean contains(Path jar) {
        try (ZipFile kit=new ZipFile(jar.toFile())) {
            return kit.getEntry(entry)!=null;
        } catch (IOException unavailable) {
            return false;
        }
    }

    boolean available(Path home) {
        if (Files.isRegularFile(Explorer.models(home).resolve(filename))) return true;
        try { return mod(home)!=null; }
        catch (IOException missing) { return false; }
    }

    private CadenceModel.Session read(InputStream stream) throws IOException {
        var weights=this==WALK ? CadenceModel.read(stream) : CadenceModel.readFlight(stream);
        return weights.new Session();
    }

    CadenceModel.Session load(Path home) throws IOException {
        Path path=Explorer.models(home).resolve(filename);
        if (Files.isRegularFile(path)) {
            try (var file=Files.newInputStream(path)) {
                return read(file);
            }
        }
        Path jar=mod(home);
        if (jar!=null) {
            try (ZipFile kit=new ZipFile(jar.toFile())) {
                var file=kit.getEntry(entry);
                if (file!=null) {
                    try (var stream=kit.getInputStream(file)) {
                        return read(stream);
                    }
                }
            }
        }
        throw new IOException("Missing "+filename+". Keep the lab beside the extracted mods folder.");
    }
}
