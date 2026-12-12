package adris.altoclef.chains;

import adris.altoclef.AltoClef;
import adris.altoclef.tasks.entity.SelfCareTask;
import adris.altoclef.tasks.resources.CollectFoodTask;
import adris.altoclef.tasks.resources.CollectMeatTask;
import adris.altoclef.tasks.speedrun.gamer.GamerTask;
import adris.altoclef.tasks.stupid.TerminatorTask;
import adris.altoclef.tasksystem.Task;
import adris.altoclef.util.helpers.FoodHelper;
import adris.altoclef.util.helpers.WorldHelper;
import baritone.Baritone;
import baritone.api.utils.Dimension;
import baritone.api.utils.RottenFleshPolicy;
import baritone.command.defaults.ExecutionControlCommands;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.component.DataComponents;
import net.minecraft.world.food.FoodProperties;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.Difficulty;

// "you're hungry with no food, shall I get some?" while a user task runs (altoOfferFoodWhenHungry). looks once a second,
// asks at most once per ran-out spell and never twice in ten minutes. #gamer is left alone: it feeds itself.
// the answer is HungryCommand, the trip for the food is FoodChain's request
public final class FoodOffer {

    // what the yes button asks for: a few meals' worth, the same units #food counts in
    public static final int UNITS = 30;
    public static final int ASK_AT_HUNGER = 14;
    public static final long GAP_MS = 10 * 60 * 1000L;
    private static final int CHECK_EVERY_TICKS = 20;
    private static final long NEVER = Long.MIN_VALUE;

    // everything shouldAsk looks at, read off the game once a check
    public record Scene(boolean settingOn, boolean userTask, boolean idleTask, boolean gamer, boolean paused,
                        boolean alive, boolean overworld, boolean creativeOrSpectator, boolean peaceful,
                        int foodScore, int hunger, boolean foodHandled, int minimumFoodAllowed) {
    }

    // the "already asked" memory. an episode is one stretch of an empty bag: it ends when any food shows up again
    public static final class Latch {
        boolean askedThisEpisode;
        long lastAskAt = NEVER;

        // every check, whatever else is going on: food in the bag ends the episode
        void observe(int foodScore) {
            if (foodScore > 0) {
                askedThisEpisode = false;
            }
        }

        void asked(long now) {
            askedThisEpisode = true;
            lastAskAt = now;
        }
    }

    private static boolean relevant(Scene s) {
        if (!s.settingOn()) return false;
        if (!s.userTask() || s.idleTask() || s.gamer()) return false;
        if (!s.alive() || !s.overworld() || s.creativeOrSpectator() || s.peaceful()) return false;
        if (s.foodScore() > 0 || s.hunger() > ASK_AT_HUNGER) return false;
        if (s.foodHandled()) return false;
        // with a minimum set the bot already goes for food by itself
        return s.minimumFoodAllowed() == 0;
    }

    public static boolean shouldAsk(Scene s, Latch latch, long now) {
        if (s.paused() || !relevant(s)) return false;
        if (latch.askedThisEpisode) return false;
        return latch.lastAskAt == NEVER || now - latch.lastAskAt >= GAP_MS;
    }

    // the food points in the bag the bot would actually eat: pufferfish, spider eyes and friends never count (holding only
    // those is holding no food), and rotten flesh stops counting once the player said no to it (altoRottenFleshPolicy).
    // the same points the "get food" trip has to bring home, see FoodChain.requestTarget
    public static int eatableScore(Iterable<ItemStack> stacks, boolean rottenIsFood) {
        int result = 0;
        for (ItemStack stack : stacks) {
            FoodHelper.Kind kind = FoodHelper.kindOf(stack.getItem());
            if (kind == FoodHelper.Kind.NOT_FOOD || kind == FoodHelper.Kind.NEVER) continue;
            if (kind == FoodHelper.Kind.ROTTEN_FLESH && !rottenIsFood) continue;
            result += nutrition(stack);
        }
        return result;
    }

    // every stack with a food component, the way StorageHelper.calculateInventoryFoodScore and CollectFoodTask count
    public static int fullScore(Iterable<ItemStack> stacks) {
        int result = 0;
        for (ItemStack stack : stacks) {
            result += nutrition(stack);
        }
        return result;
    }

    private static int nutrition(ItemStack stack) {
        FoodProperties food = stack.getItem().components().get(DataComponents.FOOD);
        return food == null ? 0 : food.nutrition() * stack.getCount();
    }

    public static boolean rottenIsFood() {
        return Baritone.settings().altoRottenFleshPolicy.value != RottenFleshPolicy.NO;
    }

    // the task tree already gets or makes food, or the chain is out getting it
    static boolean handlesFood(Task task) {
        return task != null && task.thisOrChildSatisfies(t -> t instanceof CollectFoodTask || t instanceof CollectMeatTask
                || t instanceof SelfCareTask || t instanceof TerminatorTask);
    }

    private final Latch _latch = new Latch();
    private int _ticks;
    // the question that is up. 0 = none. a click from an older question carries an older id
    private long _openId;
    private long _nextId = 1;
    private Task _owner;

    // holdOff: the rotten flesh question went up on this same check (RottenFleshOffer ticks first on the same beat), only
    // one question at a time
    public void tick(AltoClef mod, boolean holdOff) {
        Task task = mod.getUserTaskChain().getCurrentTask();
        if (_owner != task && _openId != 0) close();
        if (++_ticks < CHECK_EVERY_TICKS) return;
        _ticks = 0;
        if (!AltoClef.inGame()) return;
        LocalPlayer player = mod.getPlayer();
        if (player == null) return;
        int score = eatableScore(mod.getItemStorage().getItemStacksPlayerInventory(true), rottenIsFood());
        _latch.observe(score);
        Scene scene = scene(mod, player, score);
        if (!relevant(scene)) close();
        long now = System.currentTimeMillis();
        if (_openId == 0 && !holdOff && shouldAsk(scene, _latch, now)) {
            open(task);
        }
    }

    private static Scene scene(AltoClef mod, LocalPlayer player, int score) {
        UserTaskChain user = mod.getUserTaskChain();
        Task task = user.getCurrentTask();
        FoodChain food = mod.getFoodChain();
        boolean handled = handlesFood(task) || food.isCollecting() || food.collectRequested();
        return new Scene(Baritone.settings().altoOfferFoodWhenHungry.value,
                user.isActive(), user.isRunningIdleTask(), task instanceof GamerTask,
                ExecutionControlCommands.isPaused(),
                player.isAlive() && !player.isDeadOrDying(),
                WorldHelper.getCurrentDimension() == Dimension.OVERWORLD,
                player.isCreative() || player.isSpectator(),
                mod.getWorld() != null && mod.getWorld().getDifficulty() == Difficulty.PEACEFUL,
                score, player.getFoodData().getFoodLevel(), handled,
                Baritone.settings().altoMinimumFoodAllowed.value);
    }

    public enum Answer { NONE_OPEN, STALE, TAKEN }

    public long pendingId(Task task) {
        return task == _owner ? _openId : 0;
    }

    private void close() {
        _openId = 0;
        _owner = null;
    }

    // A new world starts a new episode. Keep counting ids so old chat buttons stay stale.
    public void reset() {
        close();
        _ticks = 0;
        _latch.askedThisEpisode = false;
        _latch.lastAskAt = NEVER;
    }

    // closes the question when the id is the open one (or no id was typed). the command says the rest
    public Answer take(Long id) {
        if (_openId == 0) return Answer.NONE_OPEN;
        if (id != null && id != _openId) return Answer.STALE;
        delivered(_openId, System.currentTimeMillis());
        close();
        return Answer.TAKEN;
    }

    // While a menu or another prompt is up this is only pending. If the task finishes
    // before the offer reaches the player, it mustn't use up the episode or cooldown.
    long open(Task task) {
        _owner = task;
        _openId = _nextId++;
        return _openId;
    }

    public void delivered(long id, long now) {
        if (id != 0 && id == _openId && !_latch.askedThisEpisode) _latch.asked(now);
    }

    Latch latch() {
        return _latch;
    }
}
