/*
 * Soprano movement laboratory, LGPL-3.0-or-later.
 */
package baritone.pathing.neural;

import baritone.pathing.neural.Course.Split;
import baritone.pathing.neural.Trials.Loadout;

import javax.swing.*;
import java.awt.*;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutionException;

/** Creates local HTML replays without a game, JDK, web server or Python. */
public final class Explorer {
    private static final List<Split> SETS = List.of(Split.test,Split.challenge_test,Split.cave_reserve,
            Split.cave_test,Split.cave_audit,Split.validation,Split.challenge_validation,Split.cave_validation);
    private static final List<Material> SURFACES = List.of(Material.STONE,Material.ICE,Material.PACKED_ICE,
            Material.BLUE_ICE,Material.SLIME,Material.HONEY,Material.SOUL_SAND,Material.SOUL_SOIL);
    private static final List<Loadout> KITS = List.of(Loadout.NORMAL,Loadout.SPEED_II,Loadout.SLOWNESS,
            Loadout.JUMP_II,Loadout.SLOW_FALL,Loadout.SOUL_SPEED_III,Loadout.HUNGRY,Loadout.USE_ITEM);
    private static final List<String> PLAYERS = List.of(
            "Distilled","Medium","Full","Takeoff","Takeoff-Full","Baseline","Script");
    private static final String HELP = """
            Cadence-1 movement lab
            Double-click this jar to choose a course, or run one of these examples
              java -jar Cadence-1-Lab.jar lane cave_reserve 740 Distilled Script cave.html
              java -jar Cadence-1-Lab.jar runway packed_ice speed_ii 32 open Distilled None ice.html
              java -jar Cadence-1-Lab.jar parkour fence_line normal 0 Flight Search posts.html
            Players   Distilled, Medium, Full, Takeoff, Takeoff-Full, Baseline, Script.
            Parkour   Flight uses the jump networks from the Soprano kit.
                      Search tests every option. Fixed tries them in order.
                      Use None for no ghost.
            Runways   8 to 32 blocks, open or tunnel. Use a new HTML filename.
            """;

    private static String friendly(Object name) {
        String text = name.toString().toLowerCase(Locale.ROOT).replace('_',' ')
                .replace(" iii"," III").replace(" ii"," II");
        if (name==Loadout.JUMP_I) return "Jump I";
        return Character.toUpperCase(text.charAt(0))+text.substring(1);
    }

    record Trial(Split split,int lane,Material floor,Loadout kit,int length,boolean tunnel,FlightLab.Kind jumps) {
        static Trial parkour(FlightLab.Kind jumps, Loadout kit, int layout) {
            if (!ParkourTrial.TRACKS.contains(jumps) || !ParkourTrial.KITS.contains(kit)
                    || layout<0 || layout>9_999_999) throw new IllegalArgumentException("Invalid parkour options");
            return new Trial(null,layout,null,kit,0,false,jumps);
        }

        static Trial generated(Split set, int lane) {
            if (!SETS.contains(set) || lane<0 || lane>9_999_999) throw new IllegalArgumentException("Invalid evaluation lane");
            return new Trial(set,lane,null,null,0,false,null);
        }

        static Trial straight(Material floor, Loadout kit, int length, String roof) {
            if (!SURFACES.contains(floor) || !KITS.contains(kit) || length<8 || length>32
                    || !List.of("open","tunnel").contains(roof)) throw new IllegalArgumentException("Invalid runway options");
            return new Trial(null,0,floor,kit,length,roof.equals("tunnel"),null);
        }

        Episode create() {
            if (jumps!=null) return FlightLab.practice(jumps,seed(),lane,kit);
            if (split!=null) {
                Episode e = new Episode(split.seed(),split,lane);
                e.reset();
                return e;
            }
            // This practice track is independent of the sampled evaluation sets.
            Episode e = new Episode(0,Split.test,0);
            e.course.kind=Course.Kind.FLAT;
            e.course.low=elevation();
            e.course.limit=length*20+100;
            e.course.kit=kit;
            Body b=new Body();
            b.x=b.z=0.5;
            b.y=elevation();
            b.vy=-b.gravity*b.airDrag(0.98f);
            b.ground=b.vertical=true;
            if (kit!=Loadout.SOUL_SPEED_III || floor.soul()) Loadouts.apply(b,kit);
            e.guide.start(b.x,b.y,b.z);
            for (int z=-4; z<=length+6; z++) {
                for (int x=-3; x<=3; x++) {
                    e.course.world.put(x,-1,z,floor);
                    if (tunnel) e.course.world.put(x,2,z,Material.STONE);
                }
                if (z>0 && z<=length) e.guide.add(0.5,b.y,z+0.5);
            }
            e.start(b);
            return e;
        }

        double elevation() { return floor==Material.SOUL_SAND ? -0.125 : floor==Material.HONEY ? -0.0625 : 0; }

        String title(Episode e) {
            if (jumps!=null) return friendly(jumps)+" · "+friendly(kit)+" · Layout "+lane;
            return split==null ? length+" blocks of "+friendly(floor)+(tunnel?" in a tunnel":"")
                    : friendly(e.course.kind)+" · "+friendly(split)+" "+lane;
        }

        long seed() { return jumps!=null ? ParkourTrial.SEED : split==null ? 0 : split.seed(); }

        String record(Path home, String player, java.util.function.Consumer<Episode> samples) throws IOException {
            if (jumps!=null) return ParkourTrial.record(home,this,player,samples);
            Path models=models(home);
            if (!PLAYERS.contains(player)) throw new IllegalArgumentException("Unknown player");
            boolean script=player.equals("Script");
            Path bin=models.resolve("Cadence-1-"+player+".bin");
            Episode e=create();
            java.util.function.Function<Episode,Action> policy;
            if (player.equals("Distilled")) {
                var actor=LocalModel.WALK.load(home);
                policy=state->actor.choose(state.frame);
            } else {
                if (!script && !Files.isRegularFile(bin)) throw new IOException("Missing model "+bin);
                policy=Lab.load(script ? "teacher" : bin.toString());
            }
            String data=Lab.record(e,state->{
                samples.accept(state);
                return policy.apply(state);
            },seed(),script ? "Scripted expert" : "Cadence-1 "+player,title(e));
            samples.accept(e);
            return data;
        }
    }

    static Path models(Path home) {
        Path installed=home.resolve("baritone/cadence");
        return Files.isDirectory(installed) ? installed : home.resolve("models");
    }

    private static Path run(Path home, Trial trial, String actor, String ghost, Path output) throws IOException {
        if (actor.equals(ghost)) throw new IllegalArgumentException("Choose a different ghost or select None.");
        if (output!=null && (!output.toString().endsWith(".html") || Files.exists(output))) {
            throw new IOException("Choose a new .html file.");
        }
        String data=trial.record(home,actor,e->{});
        String other=ghost.equals("None") ? null : trial.record(home,ghost,e->{});
        return save(home,output,data,other);
    }

    static Path save(Path home, Path output, String data, String other) throws IOException {
        if (other!=null) data=data.substring(0,data.length()-1)+",\"comparison\":"+other+"}";
        // All names and values in this JSON come from the enums above and the simulation.
        String payload="[{\"name\":\"Practice run\",\"data\":"+data+"}]";
        String page;
        try (var in=Explorer.class.getResourceAsStream("/viewer.html")) {
            if (in==null) throw new IOException("Missing viewer.html");
            String marker="id=\"bundle\">null</script>";
            String template=new String(in.readAllBytes(),StandardCharsets.UTF_8);
            if (!template.contains(marker)) throw new IOException("Missing replay placeholder");
            page=template.replace(marker,"id=\"bundle\">"+payload.replace("<","\\u003c")+"</script>");
        }
        if (output!=null) return Files.writeString(output,page,StandardOpenOption.CREATE_NEW);
        Path dir=Files.createDirectories(home.resolve("Watch/Practice"));
        return Files.writeString(Files.createTempFile(dir,"Cadence-",".html"),page);
    }

    public static void main(String[] args) throws Exception {
        Path home=Path.of(Explorer.class.getProtectionDomain().getCodeSource().getLocation().toURI()).getParent();
        if (args.length==0 && !GraphicsEnvironment.isHeadless()) {
            SwingUtilities.invokeLater(()->{
                theme();
                new Window(home).show();
            });
            return;
        }
        if (args.length==0 || args[0].equals("--help")) {
            System.out.print(HELP+"Sets      "+SETS+"\nSurfaces  "+SURFACES+"\nProfiles  "+KITS
                    +"\nParkour   "+ParkourTrial.TRACKS+"\nEffects   "+ParkourTrial.KITS+"\n");
            return;
        }
        Trial trial;
        if (args[0].equals("lane") && args.length==6) {
            trial=Trial.generated(Split.valueOf(args[1]),Integer.parseInt(args[2]));
        } else if (args[0].equals("parkour") && args.length==7) {
            trial=Trial.parkour(FlightLab.Kind.valueOf(args[1].toUpperCase(Locale.ROOT)),
                    Loadout.valueOf(args[2].toUpperCase(Locale.ROOT)),Integer.parseInt(args[3]));
        } else if (args[0].equals("runway") && args.length==8) {
            trial=Trial.straight(Material.valueOf(args[1].toUpperCase(Locale.ROOT)),
                    Loadout.valueOf(args[2].toUpperCase(Locale.ROOT)),Integer.parseInt(args[3]),args[4]);
        } else throw new IllegalArgumentException(HELP);
        int n=args.length;
        System.out.println(run(home,trial,args[n-3],args[n-2],Path.of(args[n-1])).toAbsolutePath());
    }

    static void theme() {
        for (var theme:UIManager.getInstalledLookAndFeels()) {
            if (theme.getName().equals("Nimbus")) {
                try {
                    UIManager.setLookAndFeel(theme.getClassName());
                } catch (ReflectiveOperationException | UnsupportedLookAndFeelException ignored) {
                    // The default Swing theme works on reduced Java runtimes too.
                }
                return;
            }
        }
    }

    static final class Window {
        final JFrame frame=new JFrame("Cadence-1 movement lab");
        final JTabbedPane tabs=new JTabbedPane();
        final JComboBox<String> sets=new JComboBox<>(new String[]{"Standard","Challenge","Caves · eight worlds",
                "Caves · original test","Caves · stair audit","Standard · validation",
                "Challenge · validation","Caves · validation"});
        final JComboBox<String> course=new JComboBox<>();
        final JSpinner lane=new JSpinner(new SpinnerNumberModel(0,0,9_999_999,1));
        final JComboBox<String> surfaces=new JComboBox<>(SURFACES.stream().map(Explorer::friendly).toArray(String[]::new));
        final JComboBox<String> kits=new JComboBox<>(KITS.stream().map(Explorer::friendly).toArray(String[]::new));
        final JSpinner length=new JSpinner(new SpinnerNumberModel(32,8,32,1));
        final JCheckBox tunnel=new JCheckBox("Two-block ceiling");
        final JComboBox<String> obstacles=new JComboBox<>(ParkourTrial.TRACKS.stream().map(Explorer::friendly).toArray(String[]::new));
        final JComboBox<String> effects=new JComboBox<>(ParkourTrial.KITS.stream().map(Explorer::friendly).toArray(String[]::new));
        final JSpinner layout=new JSpinner(new SpinnerNumberModel(0,0,9_999_999,1));
        final JComboBox<String> jumper=new JComboBox<>(), rival=new JComboBox<>();
        final JComboBox<String> actor=new JComboBox<>();
        final JComboBox<String> ghost=new JComboBox<>();
        final JButton play=new JButton("Run and watch");
        final JButton drive=new JButton("Try it yourself");
        final JLabel status=new JLabel("Replays stay on this computer.");
        final RoutePreview preview=new RoutePreview();
        final Path home;

        Window(Path home) {
            this.home=home;
            Path weights=models(home);
            for (String name:PLAYERS) {
                if (name.equals("Distilled")) {
                    if (!LocalModel.WALK.available(home)) continue;
                } else if (!name.equals("Script") && !Files.isRegularFile(weights.resolve("Cadence-1-"+name+".bin"))) continue;
                actor.addItem(name);
                ghost.addItem(name);
            }
            ghost.addItem("None");
            ghost.setSelectedItem(Files.isRegularFile(weights.resolve("Cadence-1-Baseline.bin"))?"Baseline":"None");
            sets.addActionListener(event->{ selectSet(); refresh(); });
            lane.addChangeListener(event->course.setSelectedIndex((int)lane.getValue()%split().count()));
            course.addActionListener(event->{
                int i=course.getSelectedIndex();
                if (i<0) return;
                int index=(int)lane.getValue()/split().count()*split().count()+i;
                if (index>9_999_999) index-=split().count();
                lane.setValue(index);
            });
            selectSet();
            course.setSelectedItem(friendly(Course.Kind.CAVE_CHICANE));
            tabs.addTab("Route",fields("Set",sets,"Course",course,"Lane number",lane));
            tabs.addTab("Runway",fields("Floor",surfaces,"Effect or gear",kits,"Length in blocks",length,"Headroom",tunnel));
            tabs.addTab("Parkour",fields("Obstacles",obstacles,"Layout number",layout,"Effect",effects));
            boolean trained=ParkourTrial.installed(home);
            if (trained) {
                jumper.addItem(ParkourTrial.FLIGHT);
                rival.addItem(ParkourTrial.FLIGHT);
            }
            for (String player:List.of(ParkourTrial.SEARCH,ParkourTrial.FIXED)) {
                jumper.addItem(player);
                rival.addItem(player);
            }
            rival.addItem("None");
            rival.setSelectedItem(trained ? ParkourTrial.SEARCH : ParkourTrial.FIXED);
            jumper.setToolTipText("Flight uses the networks. Search tests every jump. Fixed tries jumps in order.");
            var cards=new CardLayout();
            var players=new JPanel(cards);
            players.add(fields("Player",actor,"Ghost",ghost),"running");
            players.add(fields("Player",jumper,"Ghost",rival),"jumps");
            JPanel form=new JPanel(new BorderLayout(8,6));
            form.add(tabs,BorderLayout.NORTH);
            form.add(players,BorderLayout.CENTER);
            JPanel content=new JPanel(new BorderLayout(8,12));
            content.setBorder(BorderFactory.createEmptyBorder(15,15,15,15));
            content.add(preview,BorderLayout.NORTH);
            content.add(form,BorderLayout.CENTER);
            JPanel footer=new JPanel(new BorderLayout(8,8));
            play.setFont(play.getFont().deriveFont(Font.BOLD,14f));
            drive.setToolTipText("Drive the same course against the selected player.");
            JPanel runs=new JPanel(new GridLayout(1,2,8,0));
            runs.add(play);
            runs.add(drive);
            footer.add(runs,BorderLayout.NORTH);
            JPanel info=new JPanel(new BorderLayout(8,0));
            info.add(status,BorderLayout.CENTER);
            Path highlights=home.resolve("Watch/Highlights.html");
            if (Files.isRegularFile(highlights)) {
                var button=new JButton("Highlights");
                button.addActionListener(event->open(highlights,false));
                info.add(button,BorderLayout.EAST);
            }
            footer.add(info,BorderLayout.CENTER);
            JPanel galleries=new JPanel(new GridLayout(0,2,8,6));
            for (String name:List.of("Results","Physics","Simulator","Minecraft")) {
                Path file=home.resolve("Watch").resolve(name+".html");
                if (!Files.isRegularFile(file)) continue;
                JButton watch=new JButton(switch (name) {
                    case "Results" -> "Course results";
                    case "Physics" -> "Physics checks";
                    default -> name+" replays";
                });
                watch.addActionListener(event->open(file,false));
                galleries.add(watch);
            }
            if (galleries.getComponentCount()>0) footer.add(galleries,BorderLayout.SOUTH);
            content.add(footer,BorderLayout.SOUTH);
            frame.setContentPane(content);
            frame.setDefaultCloseOperation(WindowConstants.DISPOSE_ON_CLOSE);
            frame.getRootPane().setDefaultButton(play);
            play.addActionListener(event->start(false));
            drive.addActionListener(event->start(true));
            lane.addChangeListener(event->refresh());
            tabs.addChangeListener(event->{
                cards.show(players,tabs.getSelectedIndex()==2 ? "jumps":"running");
                refresh();
            });
            obstacles.addActionListener(event->refresh());
            effects.addActionListener(event->refresh());
            layout.addChangeListener(event->refresh());
            surfaces.addActionListener(event->refresh());
            kits.addActionListener(event->refresh());
            length.addChangeListener(event->refresh());
            tunnel.addItemListener(event->refresh());
            refresh();
        }

        private Trial selection() {
            return switch(tabs.getSelectedIndex()) {
                case 0 -> Trial.generated(split(),(int)lane.getValue());
                case 1 -> Trial.straight(SURFACES.get(surfaces.getSelectedIndex()),KITS.get(kits.getSelectedIndex()),
                        (int)length.getValue(),tunnel.isSelected() ? "tunnel" : "open");
                default -> Trial.parkour(ParkourTrial.TRACKS.get(obstacles.getSelectedIndex()),
                        ParkourTrial.KITS.get(effects.getSelectedIndex()),(int)layout.getValue());
            };
        }

        private void refresh() {
            Episode e=selection().create();
            preview.change(e,friendly(e.course.kit));
        }

        private JPanel fields(Object... rows) {
            JPanel form=new JPanel(new GridLayout(0,2,12,8));
            form.setBorder(BorderFactory.createEmptyBorder(12,12,12,12));
            for (int i=0;i<rows.length;i+=2) {
                JLabel label=new JLabel((String)rows[i]);
                Component widget=(Component)rows[i+1];
                label.setLabelFor(widget);
                form.add(label);
                form.add(widget);
            }
            return form;
        }

        private Split split() { return SETS.get(sets.getSelectedIndex()); }

        private void selectSet() {
            course.removeAllItems();
            for (int i=0; i<split().count(); i++) course.addItem(friendly(split().kind(i)));
            lane.setValue(0);
            course.setSelectedIndex(0);
        }

        private void start(boolean manual) {
            if (!play.isEnabled()) return;
            try {
                switch(tabs.getSelectedIndex()) {
                    case 0 -> lane.commitEdit();
                    case 1 -> length.commitEdit();
                    default -> layout.commitEdit();
                }
            } catch (java.text.ParseException e) {
                status.setText("Check the selected number.");
                return;
            }
            Trial trial=selection();
            String first=(String)(trial.jumps()==null ? actor:jumper).getSelectedItem();
            String second=(String)(trial.jumps()==null ? ghost:rival).getSelectedItem();
            play.setEnabled(false);
            drive.setEnabled(false);
            status.setText(manual ? "Preparing "+first+" as your ghost…" : "Simulating…");
            new SwingWorker<Runnable,Void>() {
                protected Runnable doInBackground() throws Exception {
                    if (manual) {
                        var race=new TimeTrial.Run(home,trial,first);
                        return ()->{
                            Path file=TimeTrial.show(frame,race,home);
                            if (file!=null) open(file,true);
                        };
                    }
                    Path file=Explorer.run(home,trial,first,second,null);
                    return ()->open(file,true);
                }
                protected void done() {
                    play.setEnabled(true);
                    drive.setEnabled(true);
                    try {
                        Runnable next=get();
                        status.setText("Replays stay on this computer.");
                        if (frame.isDisplayable()) next.run();
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                    } catch (ExecutionException e) {
                        status.setText("Could not run the simulation.");
                        JOptionPane.showMessageDialog(frame,e.getCause().getMessage(),"Cadence-1",JOptionPane.WARNING_MESSAGE);
                    }
                }
            }.execute();
        }

        private void open(Path file, boolean saved) {
            if (saved) status.setText("Saved in Watch / Practice");
            try {
                if (Desktop.isDesktopSupported() && Desktop.getDesktop().isSupported(Desktop.Action.BROWSE)) {
                    Desktop.getDesktop().browse(file.toUri());
                    return;
                }
            } catch (IOException | UnsupportedOperationException ignored) { }
            JOptionPane.showMessageDialog(frame,"Open this file in a browser\n"+file);
        }

        void show() {
            frame.pack();
            frame.setLocationRelativeTo(null);
            frame.setVisible(true);
        }
    }
}
