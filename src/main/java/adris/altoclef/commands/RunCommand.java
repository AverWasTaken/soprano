package adris.altoclef.commands;

import adris.altoclef.AltoClef;
import adris.altoclef.tasks.movement.RunFromPlayerTask;
import baritone.api.IBaritone;
import baritone.api.command.argument.IArgConsumer;
import baritone.api.command.exception.CommandException;
import java.util.Arrays;
import java.util.List;

// #hunt backwards. the distance is the runDistance setting and not an argument, so it can be changed mid run
public class RunCommand extends AltoClefCommand {

    public RunCommand(IBaritone baritone) {
        super(baritone, "run");
    }

    @Override
    protected void run(AltoClef mod, String label, IArgConsumer args) throws CommandException {
        args.requireMax(0);
        startTask(mod, new RunFromPlayerTask());
    }

    @Override
    public String getShortDesc() {
        return "Keep away from the closest player";
    }

    @Override
    public List<String> getLongDesc() {
        return Arrays.asList(
                "The run command keeps at least runDistance blocks (4 by default) between you and the closest other player. It stands still while they keep away and runs when they come closer. It never attacks them, and it never stops on its own. Set runDistance to change the distance, also while a run is going.",
                "",
                "Usage:",
                "> run - Keep away from whoever is closest until you stop it."
        );
    }
}
