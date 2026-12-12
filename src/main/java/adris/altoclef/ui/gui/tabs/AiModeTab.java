package adris.altoclef.ui.gui.tabs;

import adris.altoclef.ui.gui.facade.AiAccess;
import adris.altoclef.ui.gui.facade.Result;
import adris.altoclef.ui.gui.kit.*;

import java.util.List;
import java.util.Objects;

// Opening a saved tab, resizing the screen or inspecting a preview must never
// start a listener. Only the Start button can do that.
public final class AiModeTab extends Widget implements Tab {
    private final AiAccess access;
    private final ShellContext ctx;
    private final Button start;
    private final Button copy;
    private final Button stop;
    private Card card;
    private Card popup;
    private AiAccess.Approval pending;
    private boolean running;

    public AiModeTab(Theme theme, AiAccess access, ShellContext ctx) {
        super(theme);
        this.access = access;
        this.ctx = ctx;
        start = new Button(theme, "Start AI Mode", Button.Kind.PRIMARY, Icon.PLAY, this::start);
        copy = new Button(theme, "Copy prompt", Button.Kind.PRIMARY, Icon.COPY, this::copy);
        stop = new Button(theme, "Stop server", Button.Kind.SECONDARY, Icon.POWER, this::stop);
        refresh();
    }

    public String id() { return "ai"; }
    public String title() {
        if (!running) return "AI Mode";
        return access.approval() == null ? "AI Mode · On" : "AI Mode · Review";
    }
    public Icon icon() { return Icon.SPARKLES; }
    public Widget content() { return this; }

    @Override
    public void onShown() {
        refresh();
    }

    private void refresh() {
        boolean on = access.state().running();
        AiAccess.Approval request = on ? access.approval() : null;
        if (card != null && on == running && Objects.equals(request, pending)) {
            return;
        }
        if (popup != null) {
            ctx.closeOverlay();
        }
        running = on;
        pending = request;
        if (request != null) {
            card = new Card("Command request",
                    "Your agent needs permission for one command. Review the full command before allowing it.",
                    "You can decline this request without disconnecting the agent.",
                    new Button(theme, "Review request", Button.Kind.PRIMARY, Icon.EYE, () -> review(request)), stop);
        } else if (on) {
            card = new Card("Local server running",
                    "Paste the private prompt into Codex or Claude Code on this PC. Your agent can run commands and watch for progress, questions and deaths.",
                    "Access continues across worlds. Stop the server to revoke access. Your current task will keep running.",
                    copy, stop);
        } else {
            card = new Card("Connect a local agent",
                    "Let an agent run Soprano commands, check your inventory and follow tasks. Try asking it to collect diamonds or switch to Speedrunner.",
                    "Install Codex or Claude Code on this PC. A browser-only chat cannot reach the local Minecraft server.",
                    start, null);
        }
        layout();
    }

    private void start() {
        Result result = access.start();
        refresh();
        if (!result.ok() || !running) {
            ctx.toast(result.ok() ? Result.fail("Could not start the local server.") : result);
            return;
        }
        ctx.blur();
        popup = new Card("MCP server started",
                "AI Mode stays on until you stop the server or quit Minecraft. Copy the prompt into Codex or Claude Code installed on this PC.",
                "A browser-only chat cannot connect. Keep the prompt private. It grants control of Soprano.",
                new Button(theme, "Copy prompt", Button.Kind.PRIMARY, Icon.COPY, this::copy),
                new Button(theme, "Later", ctx::closeOverlay));
        layout();
        ctx.openOverlay(popup, () -> popup = null);
    }

    private void review(AiAccess.Approval request) {
        ctx.blur();
        Button deny = new Button(theme, "Deny", () -> decide(request.id(), false));
        // Keep Allow away from the click that opened this card. A double-click
        // on Review must not approve a command the player has not read yet.
        popup = new Card("Allow this command?", request.command(),
                "Only allow commands you understand. They can change your world, items or settings.",
                deny, new Button(theme, "Allow once", Button.Kind.PRIMARY, Icon.CHECK, () -> decide(request.id(), true)));
        layout();
        if (popup.h() > h) {
            // A partially visible command must never have a working approval button.
            popup = new Card("Command too long", "The whole request does not fit in this panel.",
                    "Enlarge the menu or ask your agent to send a shorter command.", deny, null);
            layout();
        }
        ctx.openOverlay(popup, () -> popup = null);
    }

    private void decide(long id, boolean allow) {
        ctx.closeOverlay();
        ctx.toast(access.decide(id, allow));
        refresh();
    }

    private void copy() {
        // Resolve the live endpoint on each click, including after a stop and restart.
        AiAccess.State state = access.state();
        ctx.closeOverlay();
        if (!state.running() || state.endpoint() == null || state.endpoint().isBlank()) {
            refresh();
            ctx.toast(Result.fail("Start AI Mode before copying a prompt."));
            return;
        }
        String prompt = AiPrompt.forSession(state.endpoint());
        ctx.clipboard().set(prompt);
        String read = ctx.clipboard().get();
        ctx.toast(read != null && prompt.equals(read.replace("\r\n", "\n"))
                ? Result.ok("Prompt copied. Paste it into your local agent.")
                : Result.fail("Could not copy the prompt. Check clipboard access."));
    }

    private void stop() {
        Result result = access.stop();
        refresh();
        ctx.blur();
        ctx.toast(result);
    }

    @Override
    protected void layout() {
        if (w <= 0 || h <= 0) {
            return;
        }
        int width = Math.min(theme.px(536), Math.max(0, w - 2 * theme.px(Theme.PAD)));
        card.center(width);
        if (popup != null) {
            popup.center(width);
            if (pending != null && popup.secondary != null) {
                popup.secondary.setEnabled(popup.h() <= h);
            }
        }
    }

    @Override
    public List<Widget> children() {
        return List.of(card);
    }

    @Override
    public void draw(Canvas c, Frame f) {
        if (running && !Objects.equals(access.approval(), pending)) {
            refresh();
        }
        if (popup == null) {
            card.draw(c, f);
        }
    }

    private final class Card extends Widget {
        private final String heading;
        private final String body;
        private final String note;
        private final Button primary;
        private final Button secondary;
        private final List<Widget> buttons;
        private List<String> lines;
        private List<String> notes;

        Card(String heading, String body, String note, Button primary, Button secondary) {
            super(AiModeTab.this.theme);
            this.heading = heading;
            this.body = body;
            this.note = note;
            this.primary = primary;
            this.secondary = secondary;
            buttons = secondary == null ? List.of(primary) : List.of(primary, secondary);
        }

        void center(int width) {
            int textW = Math.max(1, width - theme.px(40));
            lines = TextWrap.wrap(theme.measurer, body, theme.body, textW);
            notes = TextWrap.wrap(theme.measurer, note, theme.small, textW);
            int height = theme.px(136) + lines.size() * theme.px(19) + notes.size() * theme.px(16);
            int left = AiModeTab.this.x + (AiModeTab.this.w - width) / 2;
            int top = AiModeTab.this.y + (AiModeTab.this.h - height) / 2;
            setBounds(left, top, width, height);
            int pad = theme.px(20);
            int bh = primary.preferredHeight();
            int right = x + w - pad;
            int by = y + h - pad - bh;
            int pw = Math.min(primary.preferredWidth(), secondary == null ? textW : textW / 2);
            primary.setBounds(right - pw, by, pw, bh);
            if (secondary != null) {
                int sw = Math.min(secondary.preferredWidth(), Math.max(0, textW - pw - theme.px(8)));
                int sx = this == popup && pending != null ? x + pad : primary.x() - sw - theme.px(8);
                secondary.setBounds(sx, by, sw, bh);
            }
        }

        @Override
        public List<Widget> children() {
            return buttons;
        }

        @Override
        public boolean keyDown(int key, int mods) {
            if (this == popup && pending == null && Keys.isEnter(key)) {
                copy();
                return true;
            }
            return false;
        }

        @Override
        public void draw(Canvas c, Frame f) {
            int r = theme.px(Theme.CARD_RADIUS);
            int pad = theme.px(20);
            int left = x + pad;
            if (this == popup) {
                c.shadow(x, y, w, h, r, theme.color(Theme.SHADOW));
            }
            c.fillRoundRect(x, y, w, h, r, theme.color(Theme.SURFACE));
            c.strokeRoundRect(x, y, w, h, r, theme.color(Theme.HAIRLINE));
            c.fillRoundRect(left, y + pad, theme.px(32), theme.px(32), theme.px(9), theme.color(Theme.ACCENT_SOFT));
            c.icon(running ? Icon.CHECK : Icon.SPARKLES, left + theme.px(7), y + theme.px(27),
                    theme.px(18), theme.color(running ? Theme.PATH_START : Theme.ACCENT_TEXT));
            c.text(c.ellipsize(heading, theme.title, Math.max(0, w - theme.px(84))),
                    left + theme.px(44), y + theme.px(43), theme.title, theme.color(Theme.TEXT));
            int baseline = y + theme.px(78);
            for (String line : lines) {
                c.text(line, left, baseline, theme.body, theme.color(Theme.TEXT));
                baseline += theme.px(19);
            }
            baseline += theme.px(6);
            for (String line : notes) {
                c.text(line, left, baseline, theme.small, theme.color(Theme.TEXT_2));
                baseline += theme.px(16);
            }
            for (Widget button : buttons) {
                button.draw(c, f);
            }
        }
    }
}
