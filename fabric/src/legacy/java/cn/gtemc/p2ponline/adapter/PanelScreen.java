package cn.gtemc.p2ponline.adapter;

import cn.gtemc.p2ponline.client.RoomPanel;
import net.minecraft.class_332;
import net.minecraft.class_342;
import net.minecraft.class_4185;
import net.minecraft.class_437;
import net.minecraft.class_640;

// Screen and widget members keep their original names in 1.14 and 1.15
final class PanelScreen extends NativeScreen {
    PanelScreen(class_437 parent) {
        super(parent);
    }

    @Override
    protected void init() {
        controller.init();
    }

    @Override
    public void tick() {
        if (input != null) {
            input.method_1865();
        }
        controller.tick();
    }

    @Override
    public void onClose() {
        if (!controller.escape()) {
            back();
        }
    }

    @Override
    public boolean keyPressed(int key, int scanCode, int modifiers) {
        return submitInput(key, getFocused()) || super.keyPressed(key, scanCode, modifiers);
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double amount) {
        return controller.scroll(amount) || super.mouseScrolled(mouseX, mouseY, amount);
    }

    @Override
    public boolean mouseClicked(double x, double y, int button) {
        return controller.mousePressed(x, y, button) || super.mouseClicked(x, y, button);
    }

    @Override
    public boolean mouseDragged(double x, double y, int button, double dx, double dy) {
        return controller.mouseDragged(x, y, button) || super.mouseDragged(x, y, button, dx, dy);
    }

    @Override
    public boolean mouseReleased(double x, double y, int button) {
        return controller.mouseReleased(x, y, button) || super.mouseReleased(x, y, button);
    }

    @Override
    public void removed() {
        resetInput();
        super.removed();
    }

    @Override
    public void clearButtons() {
        setFocused(null);
        resetInput();
        children.clear();
        buttons.clear();
    }

    @Override
    public void clearButtonsKeepingInput() {
        if (getFocused() instanceof class_4185) {
            setFocused(null);
        }
        children.removeIf(child -> child instanceof class_4185);
        buttons.removeIf(widget -> widget instanceof class_4185);
    }

    @Override
    public void addButton(RoomPanel.Control control, Runnable action) {
        class_4185 button = widget(control, action, width, height);
        button.active = control.enabled;
        controller.track(control, () -> button.isHovered() || button.isFocused());
        children.add(button);
    }

    @Override
    public void addInput(RoomPanel.Control control) {
        attachInput(new class_342(font, width / 2 + control.x, height / 2 + control.y,
                control.width, control.height, controller.inputLabel()), control);
        addButton(input);
        setFocused(input);
        input.method_1876(true);
    }

    @Override
    public void render(int mouseX, int mouseY, float delta) {
        renderBackground();
        super.render(mouseX, mouseY, delta);
        controller.draw(new Canvas(font) {
            @Override
            public void fill(int left, int top, int right, int bottom, int argb) {
                class_332.fill(left, top, right, bottom, argb);
            }

            @Override
            public void text(String text, int x, int y, int argb) {
                font.method_1729(text, x, y, argb);
            }

            @Override
            protected void drawHead(class_640 player, int x, int y, int size) {
                SkinTexture.begin(player.method_2968());
                class_332.blit(x, y, size, size, 8, 8, 8, 8, 64, 64);
                class_332.blit(x, y, size, size, 40, 8, 8, 8, 64, 64);
                SkinTexture.end();
            }
        }, width, height, mouseX, mouseY);
    }
}
