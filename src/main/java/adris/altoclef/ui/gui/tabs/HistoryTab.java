package adris.altoclef.ui.gui.tabs;

import adris.altoclef.ui.gui.facade.HistoryAccess;
import adris.altoclef.ui.gui.facade.HistoryAccess.Entry;
import adris.altoclef.ui.gui.facade.HistoryAccess.Outcome;
import adris.altoclef.ui.gui.kit.*;

import java.util.List;
import java.util.Locale;

// A bounded list of work in this world. Only the action button can start something.
// The row itself stays safe to scroll, select text over, or point at for details.
public final class HistoryTab implements Tab {
    private final HistoryAccess history;
    private final ShellContext ctx;
    private final RowWidgets<Entry> rows;
    private List<Entry> shown;
    private String query = "";

    public HistoryTab(Theme theme, HistoryAccess history, ShellContext ctx) {
        this.history = history;
        this.ctx = ctx;
        rows = new RowWidgets<>(theme, theme.px(76), () -> new HistoryRow(theme)) {
            @Override
            public void draw(Canvas c, Frame f) {
                refresh();
                super.draw(c, f);
            }
        };
        rows.setKeyFunction(Entry::id);
    }

    public String id() { return "history"; }
    public String title() { return "History"; }
    public Icon icon() { return Icon.CLOCK; }
    public Widget content() { return rows; }
    public boolean hasSearch() { return true; }
    public String searchPlaceholder() { return "Search tasks or items"; }

    @Override
    public void onSearch(String text) {
        query = text.trim().toLowerCase(Locale.ROOT);
        shown = null;
        refresh();
    }

    @Override
    public void onShown() {
        refresh();
    }

    private void refresh() {
        List<Entry> entries = history.entries();
        if (entries == shown) {
            return;
        }
        shown = entries;
        rows.setEmptyText(query.isEmpty() ? "Tasks you finish in this world will appear here." : "No matching tasks.");
        rows.setItems(query.isEmpty() ? entries : entries.stream().filter(e ->
                (e.title() + " " + e.outcome().label + " " + e.reason() + " " + e.gains())
                        .toLowerCase(Locale.ROOT).contains(query)).toList());
    }

    private final class HistoryRow extends RowWidgets.Row<Entry> implements HasTooltip {
        private Entry entry;
        private Button action;
        private String detail;

        HistoryRow(Theme theme) {
            super(theme);
        }

        @Override
        public void bind(Entry item, int index) {
            if (item == entry) {
                return;
            }
            entry = item;
            detail = item.outcome().label + " · " + item.duration();
            if (!item.reason().isBlank()) {
                detail += " · " + item.reason();
            }
            // Capture this particular id. Rows can be recycled between mouse down and up.
            action = item.repeatable() ? new Button(theme, item.outcome() == Outcome.FAILED ? "Retry" : "Repeat",
                    Button.Kind.SECONDARY, Icon.RESET, () -> ctx.toast(history.repeat(item.id()))) : null;
            layout();
        }

        @Override
        public List<Widget> children() {
            return action == null ? List.of() : List.of(action);
        }

        @Override
        protected void layout() {
            if (action != null) {
                int width = action.preferredWidth();
                int height = action.preferredHeight();
                action.setBounds(x + w - theme.px(12) - width, y + (h - height) / 2, width, height);
            }
        }

        @Override
        public Tooltip tooltip() {
            return new Tooltip(entry.title(), detail + (entry.gains().isEmpty() ? "" : "\nInventory gains · " + entry.gains()), List.of());
        }

        @Override
        public void draw(Canvas c, Frame f) {
            int pad = theme.px(12);
            int size = theme.px(16);
            int gap = theme.px(4);
            c.fillRoundRect(x, y + gap, w, h - 2 * gap, theme.px(Theme.CARD_RADIUS),
                    theme.color(hovered ? Theme.HOVER : Theme.SURFACE));
            Icon glyph = switch (entry.outcome()) {
                case DONE -> Icon.CHECK;
                case FAILED -> Icon.WARNING;
                case STOPPED -> Icon.STOP;
                case REPLACED -> Icon.REPEAT;
            };
            int tint = switch (entry.outcome()) {
                case DONE -> Theme.PATH_START;
                case FAILED -> Theme.DANGER;
                default -> Theme.TEXT_2;
            };
            c.icon(glyph, x + pad, y + (h - size) / 2f, size, theme.color(tint));
            int left = x + 2 * pad + size;
            int available = Math.max(0, (action == null ? x + w : action.x()) - pad - left);
            boolean gains = !entry.gains().isEmpty();
            int top = y + theme.px(gains ? 24 : 34);
            c.text(c.ellipsize(entry.title(), theme.label, available), left, top, theme.label, theme.color(Theme.TEXT));
            c.text(c.ellipsize(detail, theme.small, available), left, top + theme.px(17), theme.small,
                    theme.color(entry.outcome() == Outcome.FAILED ? Theme.DANGER : Theme.TEXT_2));
            if (gains) {
                c.text(c.ellipsize(entry.gains(), theme.small, available), left, top + theme.px(33),
                        theme.small, theme.color(Theme.TEXT_2));
            }
            if (action != null) {
                action.draw(c, f);
            }
        }
    }
}
