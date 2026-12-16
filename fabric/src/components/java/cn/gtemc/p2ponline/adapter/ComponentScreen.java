package cn.gtemc.p2ponline.adapter;

import cn.gtemc.p2ponline.client.RoomPanel;
import net.minecraft.class_310;
import net.minecraft.class_327;
import net.minecraft.class_339;
import net.minecraft.class_342;
import net.minecraft.class_364;
import net.minecraft.class_4185;
import net.minecraft.class_437;

import java.util.List;

abstract class ComponentScreen extends KeyboardScreen {
    ComponentScreen(class_437 parent) {
        super(parent);
    }

    protected abstract void register(class_339 widget);

    protected abstract void unregister(class_339 widget);

    protected abstract void removeWidgets();

    @Override
    protected final boolean canConnect(class_310 client) {
        // Use the title screen multiplayer permission check added in 1.16
        return super.canConnect(client) && client.method_29043();
    }

    @Override
    protected void method_25426() {
        controller.init();
    }

    @Override
    public void method_25419() {
        if (!controller.escape()) {
            back();
        }
    }

    @Override
    public void method_25432() {
        resetInput();
        super.method_25432();
    }

    @Override
    public final void clearButtons() {
        method_25395(null);
        resetInput();
        removeWidgets();
    }

    @Override
    public final void clearButtonsKeepingInput() {
        if (method_25399() instanceof class_4185) {
            method_25395(null);
        }
        List<? extends class_364> children = method_25396();
        for (int i = children.size() - 1; i >= 0; --i) {
            class_364 child = children.get(i);
            if (child instanceof class_4185) {
                unregister((class_4185) child);
            }
        }
    }

    @Override
    public final void addButton(RoomPanel.Control control, Runnable action) {
        class_4185 button = widget(control, action, field_22789, field_22790);
        button.field_22763 = control.enabled;
        controller.track(control, button::method_25367);
        // MenuPainter draws the buttons. Vanilla still handles input and narration
        method_25429(button);
    }

    @Override
    public final void addInput(RoomPanel.Control control) {
        attachInput(new FocusedField(field_22793, field_22789 / 2 + control.x, field_22790 / 2 + control.y,
                control.width, control.height, controller.inputLabel()), control);
        register(input);
        method_25395(input);
    }

    private static final class FocusedField extends class_342 {
        FocusedField(class_327 font, int x, int y, int width, int height, String label) {
            super(font, x, y, width, height, Buttons.text(label));
            // AbstractWidget.setFocused is protected before 1.19.4
            method_25365(true);
        }
    }
}
