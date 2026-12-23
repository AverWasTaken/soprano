package adris.altoclef.ui.gui.mc;

import adris.altoclef.commands.CustomCommand;
import adris.altoclef.ui.gui.mc.McpProtocol.Failure;
import baritone.api.BaritoneAPI;
import baritone.api.command.ICommand;
import baritone.api.command.manager.ICommandManager;
import baritone.command.defaults.CommandAlias;

import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.regex.Pattern;

final class AiCommands {
    private static final Set<String> DIRECT = Set.of("get", "goto", "mine", "branchmine", "food", "meat", "equip",
            "follow", "farm", "explore", "locate_structure", "wait", "gamer", "stop", "pause", "resume");
    private static final Pattern LINE = Pattern.compile("[A-Za-z_?][A-Za-z0-9_]*(?: +[\\p{L}\\p{N} _.,:~+'?!={}\\[\\]-]+)?");
    private static Map<String, ICommand> builtins = Map.of();

    private AiCommands() {}

    // Capture the primary registry at construction, before add-ons can register or shadow commands.
    static void registered(ICommandManager manager) {
        if (!builtins.isEmpty()) return;
        var commands = new TreeMap<String, ICommand>();
        for (var command : manager.getRegistry().entries) {
            for (String name : command.getNames()) commands.putIfAbsent(name, command);
        }
        builtins = Map.copyOf(commands);
    }

    static boolean control(String name) {
        return name.equals("stop") || name.equals("pause") || name.equals("resume");
    }

    static boolean direct(String name, String line) {
        return DIRECT.contains(name) && (!name.equals("gamer") || line.equalsIgnoreCase("gamer"));
    }

    static String label(String line) {
        if (line.length() > 512 || !LINE.matcher(line).matches() || line.contains("..")) {
            throw new Failure("Use one local command without a prefix, file paths or separators.");
        }
        String[] words = line.toLowerCase(Locale.ROOT).split(" +");
        String name = words[0];
        if (control(name) && words.length != 1) throw new Failure("This command takes no arguments.");
        // Never let a command become a deferred chat message or a second command line. File
        // commands may use simple local names, never drive-relative paths or alternate streams.
        if ((name.equals("build") || name.equals("explorefilter")) && line.contains(":")) {
            throw new Failure("Use a plain local filename.");
        }
        if (Set.of("set", "setting", "settings").contains(name) && words.length > 1) {
            if (words[1].equals("altoidlecommand") || words[1].equals("altodeathcommand")
                    || words[1].equals("prefix") || words[1].equals("schematicfallbackextension")
                    || (words[1].equals("load") || words[1].equals("ld")) && words.length > 2) {
                throw new Failure("Change command strings and settings files directly in game.");
            }
        }
        return name;
    }

    static ICommand resolve(String name) {
        var manager = BaritoneAPI.getProvider().getPrimaryBaritone().getCommandManager();
        ICommand command = builtins.get(name);
        if (command == null || manager.getCommand(name) != command) throw new Failure("Command unavailable. Check commands.");
        if (command instanceof CommandAlias alias) {
            String target = alias.target.split(" ", 2)[0];
            if (builtins.get(target) != manager.getCommand(target)) throw new Failure("Command target changed.");
        }
        return command;
    }

    static Map<String, ?> help(String name) {
        if (name == null) {
            var descriptions = new TreeMap<String, String>();
            builtins.forEach((label, command) -> descriptions.put(label, command.getShortDesc()));
            return Map.of("commands", descriptions, "direct", DIRECT.stream().sorted().toList(),
                    "approval", "All other commands, aliases and gamer subcommands need the player's in-game approval.");
        }
        ICommand command = resolve(name);
        // CustomCommand's full description contains the player's private routine names and notes.
        String help = command instanceof CustomCommand ? "custom <name> runs an existing player-created routine."
                : name.equals("stop") ? "stop cancels the current task and clears a pause."
                : String.join("\n", command.getLongDesc());
        return Map.of("name", name, "help", help, "direct", DIRECT.contains(name));
    }
}
