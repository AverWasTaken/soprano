/*
 * Soprano movement laboratory, LGPL-3.0-or-later.
 */
package baritone.pathing.neural;

import javax.imageio.ImageIO;
import javax.swing.*;
import java.awt.*;
import java.awt.image.BufferedImage;
import java.nio.file.*;

/** Run under Xvfb. Exercise the real form without opening a desktop browser. */
public final class ExplorerCheck {
    public static void main(String[] args) throws Exception {
        Path output=Path.of(args[0]);
        Path home=Path.of(args[1]);
        SwingUtilities.invokeAndWait(()->{
            Explorer.theme();
            Explorer.Window w=new Explorer.Window(home);
            try {
                w.show();
                if (!"Cave chicane".equals(w.course.getSelectedItem())) throw new AssertionError("Default course");
                if (w.actor.getItemCount()!=2 || !"Distilled".equals(w.actor.getSelectedItem())
                        || !"Script".equals(w.actor.getItemAt(1)) || w.ghost.getItemCount()!=3
                        || !"None".equals(w.ghost.getSelectedItem())) {
                    throw new AssertionError("Expected only the installed model and the scripted player");
                }
                save(w.frame,output.resolveSibling("course.png"));
                for (int set=0;set<w.sets.getItemCount();set++) {
                    w.sets.setSelectedIndex(set);
                    for (int i=0;i<w.course.getItemCount();i++) {
                        w.course.setSelectedIndex(i);
                        if (w.preview.getAccessibleContext().getAccessibleDescription().isBlank()) {
                            throw new AssertionError("Missing preview");
                        }
                    }
                }
                w.sets.setSelectedIndex(2);
                w.lane.setValue(14251);
                if (!"Natural descent".equals(w.course.getSelectedItem())) throw new AssertionError("Lane to family");
                w.course.setSelectedIndex(2);
                if (!w.lane.getValue().equals(14250)) throw new AssertionError("Family to lane");
                w.sets.setSelectedIndex(1);
                if (!w.lane.getValue().equals(0) || w.course.getItemCount()!=32) throw new AssertionError("Challenge set");
                w.tabs.setSelectedIndex(2);
                for (int i=0;i<w.obstacles.getItemCount();i++) {
                    w.obstacles.setSelectedIndex(i);
                    w.effects.setSelectedIndex(i%w.effects.getItemCount());
                    w.layout.setValue(i*13991);
                }
                w.obstacles.setSelectedItem("Mixed posts");
                w.effects.setSelectedItem("Jump I");
                w.layout.setValue(24);
                if (!w.jumper.isShowing() || w.actor.isShowing() || !(w.preview.getAccessibleContext()
                        .getAccessibleDescription().contains("Jump I"))) throw new AssertionError("Parkour preview");
                save(w.frame,output.resolveSibling("parkour.png"));
                w.tabs.setSelectedIndex(1);
                if (!w.actor.isShowing() || w.jumper.isShowing()) throw new AssertionError("Player type");
                w.surfaces.setSelectedItem("Packed ice");
                w.kits.setSelectedItem("Speed II");
                w.length.setValue(16);
                w.tunnel.setSelected(true);
                w.actor.setSelectedItem("Script");
                w.ghost.setSelectedItem("None");
                save(w.frame,output);
                w.play.doClick();
                if (w.play.isEnabled()) throw new AssertionError("Duplicate simulation enabled");
            } catch (java.io.IOException error) {
                throw new AssertionError(error);
            } finally {
                // The worker saves a replay but skips opening it after the form closes.
                w.frame.dispose();
            }
        });
        Path folder=home.resolve("Watch/Practice");
        long deadline=System.nanoTime()+15_000_000_000L;
        while (System.nanoTime()<deadline) {
            if (Files.isDirectory(folder)) {
                try (var files=Files.list(folder)) {
                    for (Path path:files.toList()) {
                        String html=Files.readString(path);
                        if (html.contains("16 blocks of Packed ice in a tunnel")
                                && html.contains("\"profile\":\"SPEED_II\"") && html.endsWith("</html>\n")) {
                            System.out.println("Course selection and runway replay passed");
                            return;
                        }
                    }
                }
            }
            Thread.sleep(30);
        }
        throw new AssertionError("No generated HTML");
    }

    private static void save(JFrame frame,Path output) throws java.io.IOException {
        frame.validate();
        BufferedImage image=new BufferedImage(frame.getWidth(),frame.getHeight(),BufferedImage.TYPE_INT_RGB);
        Graphics2D graphics=image.createGraphics();
        frame.printAll(graphics);
        graphics.dispose();
        ImageIO.write(image,"png",output.toFile());
    }
}
