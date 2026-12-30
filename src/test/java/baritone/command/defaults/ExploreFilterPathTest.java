/*
 * This file is part of Soprano.
 *
 * Soprano is free software: you can redistribute it and/or modify
 * it under the terms of the GNU Lesser General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * Soprano is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 * GNU Lesser General Public License for more details.
 *
 * You should have received a copy of the GNU Lesser General Public License
 * along with Soprano.  If not, see <https://www.gnu.org/licenses/>.
 */

package baritone.command.defaults;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import adris.altoclef.util.helpers.ItemFixture;
import baritone.api.IBaritone;
import baritone.api.process.IExploreProcess;
import baritone.api.utils.IPlayerContext;
import baritone.command.argument.ArgConsumer;
import baritone.command.argument.CommandArguments;
import java.io.File;
import java.lang.reflect.Field;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Proxy;
import java.nio.file.Path;
import java.util.List;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;
import org.junit.BeforeClass;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

public class ExploreFilterPathTest {
    @BeforeClass
    public static void boot() {
        // the settings' default block lists need the registries
        ItemFixture.boot();
    }

    @Rule
    public TemporaryFolder tmp = new TemporaryFolder();

    private Path loaded;

    // a game folder with a real name, the way a launcher passes it. "." hides which folder the path starts from
    @Test
    public void aRelativePathStartsAtTheGameFolderTabCompleteLists() throws Exception {
        File game = tmp.newFolder("instance", ".minecraft").getCanonicalFile();
        File filter = new File(game, "filter.json");
        assertTrue(filter.createNewFile());
        ExploreFilterCommand command = command(game);

        assertEquals(List.of("filter.json"), command.tabComplete("explorefilter", args("fil")).toList());
        command.execute("explorefilter", args("filter.json"));
        assertEquals(filter.toPath(), loaded);
    }

    @Test
    public void anAbsolutePathIsLeftAlone() throws Exception {
        File filter = tmp.newFile("elsewhere.json").getCanonicalFile();
        command(tmp.newFolder("instance", ".minecraft")).execute("explorefilter", args(filter.getPath()));
        assertEquals(filter.toPath(), loaded);
    }

    private static ArgConsumer args(String line) {
        return new ArgConsumer(null, CommandArguments.from(line, true));
    }

    private ExploreFilterCommand command(File gameDirectory) throws Exception {
        Field f = sun.misc.Unsafe.class.getDeclaredField("theUnsafe");
        f.setAccessible(true);
        // the real constructor opens a window
        Minecraft mc = (Minecraft) ((sun.misc.Unsafe) f.get(null)).allocateInstance(Minecraft.class);
        Field dir = Minecraft.class.getDeclaredField("gameDirectory");
        dir.setAccessible(true);
        dir.set(mc, gameDirectory);
        IPlayerContext ctx = fake(IPlayerContext.class, (proxy, method, args) -> mc);
        IExploreProcess explore = fake(IExploreProcess.class, (proxy, method, args) -> {
            loaded = (Path) args[0];
            return null;
        });
        return new ExploreFilterCommand(fake(IBaritone.class, (proxy, method, args) ->
                method.getName().equals("getPlayerContext") ? ctx : explore)) {
            @Override
            public void logDirect(boolean logAsToast, Component... components) {
            }

            @Override
            public void logDirect(Component... components) {
            }
        };
    }

    private static <T> T fake(Class<T> type, InvocationHandler handler) {
        return type.cast(Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[]{type}, handler));
    }
}
