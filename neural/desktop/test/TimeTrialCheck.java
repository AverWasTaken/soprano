/*
 * Soprano movement laboratory, LGPL-3.0-or-later.
 */
package baritone.pathing.neural;

import javax.imageio.ImageIO;
import javax.swing.*;
import java.awt.*;
import java.awt.event.KeyEvent;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.file.*;

import static java.awt.event.KeyEvent.*;

/** Run under Xvfb. Deliver movement events to the panel only, never to other windows. */
public final class TimeTrialCheck {
    private static void release(TimeTrial view, int code) {
        KeyEvent event=new KeyEvent(view,KEY_RELEASED,System.currentTimeMillis(),0,code,CHAR_UNDEFINED);
        for (var listener:view.getKeyListeners()) listener.keyReleased(event);
    }

    private static void capture(TimeTrial view,Path output) throws IOException {
        BufferedImage image=new BufferedImage(view.getWidth(),view.getHeight(),BufferedImage.TYPE_INT_RGB);
        Graphics2D g=image.createGraphics();
        try {
            view.printAll(g);
        } finally {
            g.dispose();
        }
        ImageIO.write(image,"png",output.toFile());
    }

    private static void verify(Path home, Path output) throws IOException {
        var flat=Explorer.Trial.straight(Material.STONE,Trials.Loadout.NORMAL,16,"open");
        var r=new TimeTrial.Run(home,flat,"Script");
        JDialog dialog=new JDialog();
        try {
            TimeTrial view=new TimeTrial(dialog,r,home);
            dialog.setContentPane(view);
            dialog.pack();
            dialog.setVisible(true);
            view.advance();
            if (r.player.ticks!=0) throw new AssertionError("Clock started before input");
            view.press(VK_W);
            view.press(VK_SPACE);
            view.advance();
            if (r.player.jumps!=1 || !r.player.body.sprint || r.player.body.z<.7) throw new AssertionError("Jump");
            view.press(VK_P);
            view.advance();
            if (r.player.ticks!=2) throw new AssertionError("Pause");
            release(view,VK_P);
            view.press(VK_P);
            view.advance();
            if (r.player.ticks!=3) throw new AssertionError("Resume");
            view.press(VK_R);
            release(view,VK_R);
            if (r.player.ticks!=0 || r.player.body.z!=.5) throw new AssertionError("Restart");
            view.aim(view.getWidth()/2+120,91+(view.getHeight()-173)*3/5);
            view.press(VK_CONTROL);
            view.press(VK_W);
            if (r.player.body.sprint || r.player.body.x>=.49 || r.player.body.z!=.5) throw new AssertionError("Steering");
            release(view,VK_W);
            release(view,VK_CONTROL);
            view.press(VK_R);
            while (r.player.code==0) {
                Episode e=r.player;
                r.step(e.expert().keys(e.frame,e.body));
            }
            if (r.player.code!=Episode.SUCCESS || !r.result().equals("Tie")) throw new AssertionError("Matching input");
            capture(view,output.resolveSibling("finish.png"));
            view.press(VK_ENTER);
            if (dialog.isDisplayable()) throw new AssertionError("Save should return to the launcher");
            dialog.setVisible(true);
            var caves=Explorer.Trial.generated(Course.Split.cave_reserve,14251);
            var other=new TimeTrial.Run(home,caves,"Distilled");
            view=new TimeTrial(dialog,other,home);
            dialog.setContentPane(view);
            dialog.validate();
            capture(view,output);
            view.press(VK_W);
            for (int i=0;i<18;i++) view.advance();
            capture(view,output.resolveSibling("driving.png"));
            for (int i=0;i<2000 && other.player.code==0;i++) view.advance();
            Path saved=other.save(home);
            String html=Files.readString(saved);
            if (!html.contains("\"policy\":\"You\"") || !html.contains("\"policy\":\"Cadence-1 Distilled\"")
                    || !html.contains("\"lane\":14251")) throw new AssertionError("Comparison");
            try (var files=Files.list(home.resolve("Watch/Practice"))) {
                if (files.filter(f->f.getFileName().toString().endsWith(".html")).count()<2) {
                    throw new AssertionError("Missing manual recording");
                }
            }
            var jumps=Explorer.Trial.parkour(FlightLab.Kind.FENCE_LINE,Trials.Loadout.NORMAL,0);
            var fences=new TimeTrial.Run(home,jumps,"Search");
            if (fences.ghostResult!=Episode.SUCCESS || fences.ghost.size()<24 || fences.player.body.y!=.5) {
                throw new AssertionError("Fence replay");
            }
            view=new TimeTrial(dialog,fences,home);
            dialog.setContentPane(view);
            dialog.validate();
            capture(view,output.resolveSibling("fences.png"));
            view.press(VK_H);
            if (fences.player.ticks!=0) throw new AssertionError("Hint key started trial");
            release(view,VK_H);
            view.press(VK_H);
            release(view,VK_H);
            for (boolean sprint:new boolean[]{true,false}) {
                Keys held=new Keys(1,0,false,sprint,false,fences.heading,0);
                var hint=TimeTrial.landing(fences.player,held);
                if (hint==null || hint.ticks()<2 || fences.player.ticks!=0 || !fences.player.body.ground)
                    throw new AssertionError("Forecast changed player");
                Episode comparison=jumps.create();
                for (int i=1;i<=hint.ticks();i++) {
                    comparison.step(i==1 ? new Keys(1,0,true,sprint,false,fences.heading,0) : held);
                    if (i<hint.ticks() && (comparison.body.ground || comparison.code!=0))
                        throw new AssertionError("Missed first landing");
                }
                if (hint.x()!=comparison.body.x || hint.z()!=comparison.body.z
                        || hint.landed()!=comparison.body.ground
                        || hint.hit()!=(comparison.collisions>0)) throw new AssertionError("Wrong projection");
            }
            view.press(VK_W);
            capture(view,output.resolveSibling("jump-hint.png"));
            for (int i=0;i<80 && fences.player.code==0;i++) view.advance();
            if (fences.player.code!=Episode.FALL) throw new AssertionError("Missing fence fall");
            String attempt=Files.readString(fences.save(home));
            if (!attempt.contains("\"policy\":\"Search\"") || !attempt.contains("\"outcome\":\"fall\"")) {
                throw new AssertionError("Missing failed attempt or ghost");
            }
            fences.reset();
            if (fences.player.ticks!=0 || fences.player.body.y!=.5) throw new AssertionError("Fence reset");
            System.out.println("Time trial inputs, equal finish, caves, fenced gaps, resets and saved ghosts passed");
        } finally {
            dialog.dispose();
        }
    }

    public static void main(String[] args) throws Exception {
        SwingUtilities.invokeAndWait(()->{
            try {
                Explorer.theme();
                verify(Path.of(args[0]),Path.of(args[1]));
            } catch (IOException error) {
                throw new AssertionError(error);
            }
        });
    }
}
