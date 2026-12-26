package adris.altoclef.ui.gui.model;

import adris.altoclef.ui.gui.model.CadenceModelCatalog.Entry;
import adris.altoclef.ui.gui.model.CadenceModelCatalog.Status;
import baritone.api.Settings.CadenceModelChoice;
import org.junit.Test;

import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

public class CadenceModelCatalogTest {

    private static Entry entry(CadenceModelChoice c) {
        return CadenceModelCatalog.entryFor(c);
    }

    // a file of the right length without writing 400 MB of zeros, the catalog only ever asks for the size
    private static void sized(Path dir, String name, long bytes) throws IOException {
        Path folder = dir.resolve(CadenceModelCatalog.FOLDER);
        Files.createDirectories(folder);
        try (RandomAccessFile f = new RandomAccessFile(folder.resolve(name).toFile(), "rw")) {
            f.setLength(bytes);
        }
    }

    @Test
    public void everyChoiceHasOneRowAndDistilledIsNotTwice() {
        Set<CadenceModelChoice> rows = EnumSet.noneOf(CadenceModelChoice.class);
        for (Entry e : CadenceModelCatalog.entries()) {
            assertTrue("duplicate row " + e.choice(), rows.add(e.choice()));
        }
        // the on disk copy of the bundled weights shows up as the built in row, not as a second "Distilled"
        assertFalse(rows.contains(CadenceModelChoice.DISTILLED));
        assertSame(entry(CadenceModelChoice.BUNDLED), entry(CadenceModelChoice.DISTILLED));
        for (CadenceModelChoice c : CadenceModelChoice.values()) {
            assertNotNull(c.name(), entry(c));
            assertTrue(c.name(), c == CadenceModelChoice.DISTILLED || rows.contains(c));
        }
        Set<String> names = new HashSet<>();
        for (Entry e : CadenceModelCatalog.entries()) {
            assertTrue("duplicate name " + e.name(), names.add(e.name()));
        }
    }

    @Test
    public void exactlyOneRecommendedAndItShipsWithTheMod() {
        int n = 0;
        for (Entry e : CadenceModelCatalog.entries()) {
            if (e.recommended()) {
                n++;
                assertTrue(e.included());
                assertEquals(CadenceModelCatalog.Load.LIGHT, e.load());
            }
            // only the built in one has no file, everything else is optional and named like CadenceDriver opens it
            assertEquals(e.choice() == CadenceModelChoice.BUNDLED, e.included());
            if (!e.included()) {
                assertTrue(e.file(), e.file().startsWith("Cadence-1-") && e.file().endsWith(".bin"));
            }
        }
        assertEquals(1, n);
        assertSame(CadenceModelCatalog.entries().get(0), entry(CadenceModelChoice.BUNDLED));
    }

    @Test
    public void fileSizesMatchTheReleases() {
        // neural/results/student and neural/results/full
        assertEquals(15_599_732L, entry(CadenceModelChoice.BUNDLED).fileBytes());
        assertEquals(410_353_780L, entry(CadenceModelChoice.FULL).fileBytes());
        assertEquals(entry(CadenceModelChoice.FULL).fileBytes(), entry(CadenceModelChoice.TAKEOFF_FULL).fileBytes());
        assertEquals(entry(CadenceModelChoice.BUNDLED).fileBytes(), entry(CadenceModelChoice.TAKEOFF).fileBytes());
        assertEquals("15 MB", entry(CadenceModelChoice.BUNDLED).memory());
        assertEquals("100 MB", entry(CadenceModelChoice.MEDIUM).memory());
        assertEquals("391 MB", entry(CadenceModelChoice.FULL).memory());
    }

    @Test
    public void bundledSizeMatchesTheJar() throws IOException {
        Path jarCopy = Path.of("src/main/resources/assets/soprano/cadence/Cadence-1.bin");
        if (Files.isRegularFile(jarCopy)) {
            assertEquals(entry(CadenceModelChoice.BUNDLED).fileBytes(), Files.size(jarCopy));
        }
    }

    @Test
    public void statusIsOneStatPerFile() throws IOException {
        Path dir = Files.createTempDirectory("cadence-picker");
        Entry full = entry(CadenceModelChoice.FULL);
        Entry medium = entry(CadenceModelChoice.MEDIUM);
        assertEquals(Status.INCLUDED, CadenceModelCatalog.status(entry(CadenceModelChoice.BUNDLED), dir));
        assertEquals(Status.INCLUDED, CadenceModelCatalog.status(entry(CadenceModelChoice.BUNDLED), null));
        assertEquals(Status.MISSING, CadenceModelCatalog.status(full, dir));
        assertEquals(Status.MISSING, CadenceModelCatalog.status(full, null));
        sized(dir, full.file(), full.fileBytes());
        assertEquals(Status.READY, CadenceModelCatalog.status(full, dir));
        // half a download is still there, but say so
        sized(dir, medium.file(), medium.fileBytes() / 2);
        assertEquals(Status.ODD_SIZE, CadenceModelCatalog.status(medium, dir));
        assertTrue(CadenceModelCatalog.usable(Status.ODD_SIZE));
        assertFalse(CadenceModelCatalog.usable(Status.MISSING));
        // a folder named like the file is not the file
        Files.createDirectories(dir.resolve(CadenceModelCatalog.FOLDER).resolve(entry(CadenceModelChoice.TAKEOFF).file()));
        assertEquals(Status.MISSING, CadenceModelCatalog.status(entry(CadenceModelChoice.TAKEOFF), dir));

        Map<CadenceModelChoice, Status> scan = CadenceModelCatalog.scan(dir);
        assertEquals(Status.READY, scan.get(CadenceModelChoice.FULL));
        assertEquals(Status.MISSING, scan.get(CadenceModelChoice.BASELINE));
        assertFalse(scan.containsKey(CadenceModelChoice.DISTILLED));
    }

    @Test
    public void aMissingFileLoadsDistilledSoThatIsWhatWeSay() throws IOException {
        Path dir = Files.createTempDirectory("cadence-picker");
        Entry distilled = entry(CadenceModelChoice.BUNDLED);
        Map<CadenceModelChoice, Status> none = CadenceModelCatalog.scan(dir);
        assertSame(distilled, CadenceModelCatalog.effective(CadenceModelChoice.FULL, none));
        assertSame(distilled, CadenceModelCatalog.effective(CadenceModelChoice.DISTILLED, none));
        assertSame(distilled, CadenceModelCatalog.effective(CadenceModelChoice.BUNDLED, none));
        Entry full = entry(CadenceModelChoice.FULL);
        sized(dir, full.file(), full.fileBytes());
        assertSame(full, CadenceModelCatalog.effective(CadenceModelChoice.FULL, CadenceModelCatalog.scan(dir)));
    }

    @Test
    public void overrideShowsJustTheFileName() {
        assertNull(CadenceModelCatalog.overrideName(null));
        assertNull(CadenceModelCatalog.overrideName("  "));
        assertEquals("Mine.bin", CadenceModelCatalog.overrideName("/home/someone/models/Mine.bin"));
        assertEquals("Mine.bin", CadenceModelCatalog.overrideName("Mine.bin"));
    }

    @Test
    public void downloadsIsTheFixedHttpsPage() {
        assertEquals("https://huggingface.co/SopranoMC/Cadence-1", CadenceModelCatalog.DOWNLOADS);
        assertEquals("https", java.net.URI.create(CadenceModelCatalog.DOWNLOADS).getScheme());
    }

    @Test
    public void heavyModelsDoNotSellThemselvesAsBetter() {
        for (Entry e : CadenceModelCatalog.entries()) {
            String words = (e.tagline() + " " + e.about()).toLowerCase(java.util.Locale.ROOT);
            assertFalse(e.name(), words.contains("better"));
            assertFalse(e.name(), words.contains("best"));
            assertFalse(e.name(), e.timing().isBlank() || e.needs().isBlank() || e.about().isBlank());
        }
    }
}
