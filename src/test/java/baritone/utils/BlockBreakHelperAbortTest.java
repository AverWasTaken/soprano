package baritone.utils;

import adris.altoclef.util.helpers.ItemFixture;
import baritone.api.BaritoneAPI;
import baritone.api.Settings;
import baritone.api.utils.IPlayerContext;
import baritone.api.utils.IPlayerController;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import org.junit.BeforeClass;
import org.junit.Test;

import java.lang.reflect.Field;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

// the server keeps a dig (and its hit sound) going until it hears an abort, and the client's stopDestroyBlock only
// sends one if it thinks it's mid break. the fake controller plays that same gate, so "reset" without "abort" is the bug
public class BlockBreakHelperAbortTest {

    private static LocalPlayer player;

    @BeforeClass
    public static void boot() throws Exception {
        ItemFixture.boot();
        // never touched, stopBreakingBlock just wants to know there is one
        Field f = sun.misc.Unsafe.class.getDeclaredField("theUnsafe");
        f.setAccessible(true);
        player = (LocalPlayer) ((sun.misc.Unsafe) f.get(null)).allocateInstance(LocalPlayer.class);
    }

    // a MultiPlayerGameMode that only remembers isDestroying and what went over the wire
    private static final class FakeController {
        boolean destroying;
        final List<String> sent = new ArrayList<>();

        IPlayerController proxy() {
            return (IPlayerController) Proxy.newProxyInstance(IPlayerController.class.getClassLoader(), new Class<?>[]{IPlayerController.class}, (p, method, args) -> {
                switch (method.getName()) {
                    case "setHittingBlock":
                        destroying = (Boolean) args[0];
                        return null;
                    case "hasBrokenBlock":
                        return !destroying;
                    case "resetBlockRemoving":
                        if (destroying) {
                            sent.add("abort");
                            destroying = false;
                        }
                        return null;
                    default:
                        throw new UnsupportedOperationException(method.getName());
                }
            });
        }
    }

    private static BlockBreakHelper helper(FakeController controller) {
        IPlayerController pc = controller.proxy();
        IPlayerContext ctx = (IPlayerContext) Proxy.newProxyInstance(IPlayerContext.class.getClassLoader(), new Class<?>[]{IPlayerContext.class}, (p, method, args) -> {
            switch (method.getName()) {
                case "player":
                    return player;
                case "playerController":
                    return pc;
                case "objectMouseOver":
                    // looking at nothing, the else branch
                    return null;
                default:
                    throw new UnsupportedOperationException(method.getName());
            }
        });
        return new BlockBreakHelper(ctx);
    }

    // a real mid break needs a world and a Minecraft to click with, so set the one bit tick() would have left behind
    private static void midBreak(BlockBreakHelper helper) throws Exception {
        Field f = BlockBreakHelper.class.getDeclaredField("wasHitting");
        f.setAccessible(true);
        f.setBoolean(helper, true);
    }

    @Test
    public void itemSaverProtectsTheLastUsesOfAPickaxe() {
        Settings settings = BaritoneAPI.getSettings();
        boolean save = settings.itemSaver.value;
        int threshold = settings.itemSaverThreshold.value;
        try {
            settings.itemSaver.value = true;
            settings.itemSaverThreshold.value = 10;
            ItemStack pick = new ItemStack(Items.NETHERITE_PICKAXE);
            pick.setDamageValue(pick.getMaxDamage() - 11);
            assertFalse(ToolSet.shouldSave(pick));
            pick.setDamageValue(pick.getMaxDamage() - 10);
            assertTrue(ToolSet.shouldSave(pick));
            assertFalse(ToolSet.shouldSave(new ItemStack(Items.FIREWORK_ROCKET)));
            settings.itemSaver.value = false;
            assertFalse(ToolSet.shouldSave(pick));
        } finally {
            settings.itemSaver.value = save;
            settings.itemSaverThreshold.value = threshold;
        }
    }

    @Test
    public void leaveTheOtherAutoToolsSlotAloneOnlyForThisDig() throws Exception {
        BlockBreakHelper helper = helper(new FakeController());
        BlockPos leaves = new BlockPos(2, 82, 0);
        midBreak(helper);
        helper.recordToolChange(leaves, 3, 1);
        assertTrue(helper.usesExternalTool(leaves, 1));
        assertFalse(helper.usesExternalTool(leaves, 3));
        assertFalse(helper.usesExternalTool(leaves.above(), 1));

        // only the initial click goes through the other auto tool
        helper.recordToolChange(leaves, 1, 1);
        assertTrue(helper.usesExternalTool(leaves, 1));
        helper.tick(false);
        assertFalse(helper.usesExternalTool(leaves, 1));
    }

    @Test
    public void ordinaryClicksAndInstantBreaksDontOverrideAutoTool() throws Exception {
        BlockBreakHelper helper = helper(new FakeController());
        BlockPos pos = BlockPos.ZERO;
        helper.recordToolChange(pos, 3, 1);
        assertFalse(helper.usesExternalTool(pos, 1));
        midBreak(helper);
        helper.recordToolChange(pos, 1, 1);
        assertFalse(helper.usesExternalTool(pos, 1));
        helper.recordToolChange(pos, 3, 1);
        helper.recordToolChange(pos.above(), 1, 1);
        assertFalse(helper.usesExternalTool(pos, 1));
        assertFalse(helper.usesExternalTool(pos.above(), 1));
    }

    @Test
    public void stopBreakingBlockSendsTheAbort() throws Exception {
        FakeController controller = new FakeController();
        BlockBreakHelper helper = helper(controller);
        midBreak(helper);
        // what tick() leaves the client at between ticks, the reason the old stop never sent anything
        controller.destroying = false;
        helper.stopBreakingBlock();
        assertEquals(List.of("abort"), controller.sent);
        // and the client is told we're not mid break again, or vanilla's own stopDestroyBlock aborts a second time
        assertFalse(controller.destroying);
    }

    @Test
    public void lettingGoMidBreakSendsTheAbort() throws Exception {
        FakeController controller = new FakeController();
        BlockBreakHelper helper = helper(controller);
        midBreak(helper);
        helper.tick(false);
        assertEquals(List.of("abort"), controller.sent);
        // once is plenty
        helper.tick(false);
        helper.stopBreakingBlock();
        assertEquals(List.of("abort"), controller.sent);
    }

    @Test
    public void holdingTheClickWithTheAimOffTheBlockAbortsToo() throws Exception {
        // vanilla's continueAttack stops the dig when the crosshair leaves the block, held button or not
        FakeController controller = new FakeController();
        BlockBreakHelper helper = helper(controller);
        midBreak(helper);
        helper.tick(true);
        assertEquals(List.of("abort"), controller.sent);
    }

    @Test
    public void noDigInFlightMeansNothingToAbort() {
        // where a finished break leaves us: tick() clears wasHitting the tick the block goes (that path wants a real
        // world and Minecraft to click with, so this starts from the state instead). a release or a stop stays quiet
        FakeController controller = new FakeController();
        BlockBreakHelper helper = helper(controller);
        helper.tick(false);
        helper.tick(true);
        helper.stopBreakingBlock();
        assertEquals(List.of(), controller.sent);
    }
}
