package adris.altoclef.ui.gui.tabs;

import adris.altoclef.ui.gui.facade.Result;
import adris.altoclef.ui.gui.facade.SettingsAccess;
import adris.altoclef.ui.gui.facade.SettingsAccess.SettingView;
import adris.altoclef.ui.gui.kit.Button;
import adris.altoclef.ui.gui.kit.Canvas;
import adris.altoclef.ui.gui.kit.Control;
import adris.altoclef.ui.gui.kit.Dropdown;
import adris.altoclef.ui.gui.kit.Frame;
import adris.altoclef.ui.gui.kit.Icon;
import adris.altoclef.ui.gui.kit.ShellContext;
import adris.altoclef.ui.gui.kit.TextField;
import adris.altoclef.ui.gui.kit.Theme;
import adris.altoclef.ui.gui.kit.Widget;
import adris.altoclef.ui.gui.model.MovementProfiles;
import adris.altoclef.ui.gui.model.MovementProfiles.Profile;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

// Preview a profile before applying it. Save as always captures the current settings, including
// any individual changes, and never the pending choice in the picker.
final class MovementProfileBar extends Control {

    static final int HEIGHT = 84;

    private final ShellContext ctx;
    private final SettingsAccess settings;
    private final Runnable reload;
    private final Dropdown pick;
    private final TextField name;
    private final Button apply;
    private final Button saveAs;
    private final Button save;
    private final Button delete;
    private final Button confirm;
    private final Button cancel;
    private final List<Profile> profiles = new ArrayList<>();
    private List<Widget> controls = List.of();
    private String active = "Custom";
    private String hint;
    private boolean taskOverride;

    MovementProfileBar(Theme theme, ShellContext ctx, SettingsAccess settings, Runnable reload) {
        super(theme);
        this.ctx = ctx;
        this.settings = settings;
        this.reload = reload;
        pick = new Dropdown(theme, List.of(), 0, i -> browse(), ctx);
        pick.setMinMenuWidth(theme.px(240));
        apply = new Button(theme, "Apply", Button.Kind.PRIMARY, null,
                () -> finish(settings.applyProfile(selected()), selected().name()));
        saveAs = new Button(theme, "Save as", this::editName);
        name = new TextField(theme, "Profile name", s -> save()).withClipboard(ctx.clipboard());
        save = new Button(theme, "Save", Button.Kind.PRIMARY, null, this::save);
        name.setOnChange(s -> updateName());
        delete = new Button(theme, "", Button.Kind.GHOST, Icon.TRASH, this::askDelete);
        confirm = new Button(theme, "Delete", Button.Kind.DANGER, null,
                () -> finish(settings.deleteProfile(selected().name()), null));
        cancel = new Button(theme, "Cancel", Button.Kind.GHOST, null, this::browse);
    }

    void reload(Map<String, SettingView> values) {
        profiles.clear();
        profiles.addAll(MovementProfiles.PRESETS);
        profiles.addAll(settings.customProfiles());
        pick.setOptions(profiles.stream().map(p -> custom(p) ? "Custom · " + p.name() : p.name()).toList(), 0);
        sync(values);
    }

    void sync(Map<String, SettingView> values) {
        taskOverride = MovementProfiles.KEYS.stream().anyMatch(settings::temporarilyOverridden);
        int match = -1;
        for (int i = 0; i < profiles.size(); i++) {
            Profile p = profiles.get(i);
            boolean same = p.values().entrySet().stream().allMatch(e -> {
                SettingView v = values.get(e.getKey());
                return v != null && SettingWords.sameValue(v.kind(), v.value(), e.getValue());
            });
            if (same) {
                match = i;
                // Keep a just-saved name even if its values also match a built-in.
                if (p.name().equals(active)) {
                    break;
                }
            }
        }
        active = match < 0 ? "Custom" : profiles.get(match).name();
        pick.setSelected(match < 0 ? 1 : match);
        browse();
    }

    private Profile selected() {
        return profiles.get(pick.selected());
    }

    private boolean custom(Profile p) {
        return !MovementProfiles.PRESETS.contains(p);
    }

    private void browse() {
        Profile p = selected();
        apply.setEnabled(!active.equals(p.name()));
        hint = p.description();
        show(custom(p) ? List.of(pick, apply, saveAs, delete) : List.of(pick, apply, saveAs));
    }

    private void editName() {
        name.setText("");
        updateName();
        show(List.of(name, save, cancel));
        ctx.focus(name);
    }

    private boolean exists(String text) {
        return profiles.stream().anyMatch(p -> p.name().equalsIgnoreCase(text));
    }

    private void updateName() {
        String text = name.text().strip();
        String problem = MovementProfiles.nameProblem(text);
        boolean replace = problem == null && exists(text);
        name.setInvalid(!text.isEmpty() && problem != null);
        save.setEnabled(problem == null);
        save.setKind(replace ? Button.Kind.DANGER : Button.Kind.PRIMARY);
        save.setText(replace ? "Replace" : "Save");
        hint = name.invalid() ? problem : replace ? "Replace this saved profile with your current settings?"
                : "Save your current movement settings under a name.";
        layout();
    }

    private void save() {
        String text = name.text().strip();
        if (save.enabled()) {
            finish(settings.saveProfile(text, exists(text)), text);
        }
    }

    private void askDelete() {
        hint = "Delete this saved profile? Current settings will stay as they are.";
        show(List.of(pick, confirm, cancel));
    }

    private void finish(Result result, String chosen) {
        ctx.toast(result);
        if (result.ok()) {
            active = chosen;
            reload.run();
        }
    }

    private void show(List<Widget> next) {
        for (Widget k : controls) {
            if (k.isFocused() && !next.contains(k)) {
                k.setFocused(false);
            }
        }
        controls = next;
        layout();
    }

    @Override
    public List<Widget> children() {
        return controls;
    }

    @Override
    protected void layout() {
        int by = y + theme.px(30);
        int right = x + w;
        for (int i = controls.size() - 1; i >= 0; i--) {
            Widget k = controls.get(i);
            int width = i == 0 ? Math.max(0, right - x) : k.preferredWidth();
            k.setBounds(right - width, by, width, theme.px(Theme.CONTROL_H));
            right -= width + theme.px(6);
        }
    }

    @Override
    public void draw(Canvas c, Frame f) {
        stamp(f);
        String title = "Movement profile";
        float tw = c.measure(title, theme.label);
        c.text(title, x, baseline(c, theme.label, y + theme.px(8), theme.px(18)), theme.label, theme.color(Theme.TEXT));
        String using = theme.measurer.ellipsize((taskOverride ? "Task overrides · " : "Current · ") + active,
                theme.smallLabel, Math.max(0, w - tw - theme.px(8)));
        c.text(using, x + w - c.measure(using, theme.smallLabel),
                baseline(c, theme.smallLabel, y + theme.px(8), theme.px(18)), theme.smallLabel, theme.color(Theme.ACCENT_TEXT));
        for (Widget k : controls) {
            k.draw(c, f);
        }
        c.text(theme.measurer.ellipsize(hint, theme.small, w), x, baseline(c, theme.small, y + theme.px(64), theme.px(18)),
                theme.small, theme.color(Theme.TEXT_2));
    }
}
