package cn.gtemc.p2ponline.client;

import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.BooleanSupplier;

public final class MenuController {
    private final MenuView view;
    private final RoomPanel panel;
    private final Map<String, BooleanSupplier> focus = new HashMap<>();
    List<RoomPanel.Control> frame = Collections.emptyList();
    // Click validation uses the original widget list even after labels change
    private List<RoomPanel.Control> displayed;
    private int poll;
    private boolean changed;
    private boolean scrolled;
    private String inputId;
    private int centerX;
    private int centerY;
    private RoomPanel.Control scrollbar;
    private boolean dragging;
    private double grabY;
    private double lastDragY;

    public MenuController(MenuView view) {
        this(view, new RoomPanel(view));
    }

    MenuController(MenuView view, RoomPanel panel) {
        this.view = view;
        this.panel = panel;
    }

    public void openSettings() {
        panel.openSettings();
    }

    public String inputLabel() {
        return panel.inputLabel();
    }

    public void track(RoomPanel.Control control, BooleanSupplier hoveredOrFocused) {
        focus.put(control.id, hoveredOrFocused);
    }

    public void draw(MenuCanvas canvas, int width, int height, int mouseX, int mouseY) {
        if (frame.isEmpty()) return;
        centerX = width / 2;
        centerY = height / 2;
        new MenuPainter(canvas, centerX, centerY, mouseX, mouseY).paint(frame, focus, view.inputValue());
    }

    public boolean escape() {
        return activate(panel.backAction()) || panel.deciding();
    }

    public boolean submit() {
        return activate("connect");
    }

    public boolean scroll(double amount) {
        if (changed || !panel.scroll(amount)) return false;
        scrolled = true;
        return true;
    }

    public boolean mousePressed(double x, double y, int button) {
        if (button != 0) return false;
        dragging = false;
        RoomPanel.Control bar = scrollbar;
        if (changed || bar == null || !Double.isFinite(x) || !Double.isFinite(y)) return false;
        double localX = x - centerX - bar.x;
        double localY = y - centerY - bar.y;
        // The scrollbar hit area stops short of the player rows
        if (localX < -2 || localX >= bar.width + 3 || localY < 0 || localY >= bar.height) return false;
        dragging = true;
        lastDragY = y;
        grabY = localY - bar.thumbTop;
        if (grabY < 0 || grabY >= bar.thumbHeight) {
            grabY = bar.thumbHeight / 2.0;
            moveThumb(y);
        }
        return true;
    }

    public boolean mouseDragged(double x, double y, int button) {
        if (button != 0 || !dragging) return false;
        if (y != lastDragY && Double.isFinite(y)) {
            moveThumb(y);
        }
        return true;
    }

    public boolean mouseReleased(double x, double y, int button) {
        if (!mouseDragged(x, y, button)) return false;
        dragging = false;
        return true;
    }

    private void moveThumb(double y) {
        RoomPanel.Control bar = scrollbar;
        lastDragY = y;
        if (changed || bar == null || bar.height <= bar.thumbHeight) {
            dragging = false;
            return;
        }
        double offset = y - centerY - bar.y - grabY;
        if (panel.scrollTo(offset / (bar.height - bar.thumbHeight))) {
            scrolled = true;
        }
    }

    private boolean activate(String id) {
        if (changed) return true;
        for (RoomPanel.Control control : frame) {
            if (control.id.equals(id) && control.enabled && !control.label) {
                panel.press(id, view.inputValue());
                changed = true;
                return true;
            }
        }
        return false;
    }

    public void init() {
        dragging = false;
        if (inputId != null && !changed) {
            panel.rememberInput(view.inputValue());
        }
        view.clearButtons();
        display(panel.buttons(), false);
    }

    public void tick() {
        boolean search = "guestSearch".equals(inputId);
        boolean edited = search && panel.updateSearch(view.inputValue());
        if (!changed && !edited && !scrolled && ++poll < 4) return;
        poll = 0;
        scrolled = false;
        boolean action = changed;
        if (action || edited) {
            dragging = false;
        }
        changed = false;
        List<RoomPanel.Control> next = panel.buttons();
        if (sameWidgets(next)) {
            updateFrame(next);
            return;
        }
        if (!action && inputId != null && !search) {
            panel.rememberInput(view.inputValue());
            next = panel.buttons();
        }
        boolean keep = search && next.stream().anyMatch(c -> "guestSearch".equals(c.id));
        if (keep) {
            view.clearButtonsKeepingInput();
        } else {
            view.clearButtons();
        }
        display(next, keep);
    }

    private boolean sameWidgets(List<RoomPanel.Control> next) {
        if (displayed == null) return false;
        int i = 0;
        for (RoomPanel.Control current : next) {
            if (current.label) continue;
            while (i < displayed.size() && displayed.get(i).label) {
                i++;
            }
            if (i == displayed.size()) return false;
            if (!canReuse(displayed.get(i++), current)) return false;
        }
        while (i < displayed.size()) {
            if (!displayed.get(i++).label) return false;
        }
        return true;
    }

    private static boolean canReuse(RoomPanel.Control previous, RoomPanel.Control current) {
        // Widget reuse preserves focus during search and countdown updates
        if ("guestSearch".equals(current.id) || current.hasCountdown()) {
            return current.id.equals(previous.id);
        }
        return previous.equals(current);
    }

    private void updateFrame(List<RoomPanel.Control> controls) {
        frame = controls;
        scrollbar = null;
        for (RoomPanel.Control c : controls) {
            if (c.style == RoomPanel.Style.SCROLL) {
                scrollbar = c;
            }
        }
        if (scrollbar == null) {
            dragging = false;
        }
    }

    private void display(List<RoomPanel.Control> controls, boolean keepInput) {
        focus.clear();
        inputId = null;
        displayed = controls;
        updateFrame(controls);
        for (RoomPanel.Control control : controls) {
            if (control.label) continue;
            if (control.maxLength > 0) {
                inputId = control.id;
                if (!keepInput) {
                    view.addInput(control);
                }
                continue;
            }
            view.addButton(control, () -> {
                if (control.enabled && displayed == controls && !changed) {
                    panel.press(control.id, view.inputValue());
                    changed = true;
                }
            });
        }
    }
}
