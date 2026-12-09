package adris.altoclef.commands;

import adris.altoclef.AltoClef;
import adris.altoclef.chains.FoodOffer;
import adris.altoclef.chains.UserTaskChain;
import adris.altoclef.tasks.resources.CollectFoodTask;
import adris.altoclef.tasks.speedrun.gamer.GamerTask;
import baritone.api.IBaritone;
import baritone.api.command.argument.IArgConsumer;
import baritone.api.command.exception.CommandException;
import baritone.api.command.exception.CommandInvalidStateException;

import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.stream.Stream;

// the answer to "you're hungry with no food, shall I get some?" (FoodOffer). the [Yes] and [No] in chat run this with the
// question's id on the end, so a click on an old question can't answer a new one. typed without an id it answers the open one
public class HungryCommand extends AltoClefCommand {

    public HungryCommand(IBaritone baritone) {
        super(baritone, "hungry");
    }

    @Override
    protected void run(AltoClef mod, String label, IArgConsumer args) throws CommandException {
        args.requireMin(1);
        args.requireMax(2);
        String word = args.getString().toLowerCase(Locale.ROOT);
        boolean yes;
        if (word.equals("yes") || word.equals("y")) {
            yes = true;
        } else if (word.equals("no") || word.equals("n")) {
            yes = false;
        } else {
            throw new CommandInvalidStateException("yes or no");
        }
        Long id = null;
        if (args.hasAny()) {
            try {
                id = Long.parseLong(args.getString());
            } catch (NumberFormatException e) {
                throw new CommandInvalidStateException("that's not a question id");
            }
        }
        UserTaskChain user = mod.getUserTaskChain();
        // #gamer looks after its own food, nothing here may touch it
        if (user.getCurrentTask() instanceof GamerTask) {
            mod.log("#gamer gets its own food, nothing to answer.");
            done();
            return;
        }
        switch (mod.getFoodOffer().take(id)) {
            case NONE_OPEN -> {
                mod.log("I'm not asking about food right now.");
                done();
                return;
            }
            case STALE -> {
                mod.log("That was an older question, answer the latest one.");
                done();
                return;
            }
            case TAKEN -> {
            }
        }
        if (!yes) {
            mod.log("Okay, I won't get food.");
            done();
            return;
        }
        if (user.isActive() && !user.isRunningIdleTask()) {
            // a new user task would replace the one running. the food chain outranks it instead and hands it back after
            mod.getFoodChain().requestCollect(FoodOffer.UNITS);
            mod.log("Okay, getting some food first, then back to the task.");
            done();
            return;
        }
        // nothing to come back to: same as #food 30
        startTask(mod, new CollectFoodTask(FoodOffer.UNITS));
    }

    @Override
    public Stream<String> tabComplete(String label, IArgConsumer args) throws CommandException {
        if (args.hasExactlyOne()) {
            String typed = args.peekString().toLowerCase(Locale.ROOT);
            return Stream.of("yes", "no").filter(s -> s.startsWith(typed));
        }
        return Stream.empty();
    }

    @Override
    public String getShortDesc() {
        return "Answer the get-food question";
    }

    @Override
    public List<String> getLongDesc() {
        return Arrays.asList(
                "While a task runs (not #gamer) and you are hungry with no food left, Soprano asks in chat if it",
                "should get food for you (see the altoOfferFoodWhenHungry setting). Click [Yes] or [No] there,",
                "or answer with this command.",
                "",
                "Usage:",
                "> hungry yes - Get some food, then carry on with the task",
                "> hungry no - Leave it"
        );
    }
}
