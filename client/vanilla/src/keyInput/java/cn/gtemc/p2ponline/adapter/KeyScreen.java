package cn.gtemc.p2ponline.adapter;

import cn.gtemc.p2ponline.client.MenuController;
import cn.gtemc.p2ponline.client.MenuView;
import com.mojang.blaze3d.platform.InputConstants;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;

abstract class KeyScreen extends Screen implements MenuView {
    protected final MenuController controller = new MenuController(this);

    KeyScreen(Component title) {
        super(title);
    }

    abstract boolean submitCode();

    // GLFW numbers the left button 0, SDL numbers it 1
    private static int button(MouseButtonEvent event) {
        return event.button() == InputConstants.MOUSE_BUTTON_LEFT ? 0 : -1;
    }

    @Override
    public boolean keyPressed(KeyEvent event) {
        if (event.isConfirmation() && submitCode()) return true;
        return super.keyPressed(event);
    }

    @Override
    public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
        return controller.mousePressed(event.x(), event.y(), button(event))
                || super.mouseClicked(event, doubleClick);
    }

    @Override
    public boolean mouseDragged(MouseButtonEvent event, double dx, double dy) {
        return controller.mouseDragged(event.x(), event.y(), button(event)) || super.mouseDragged(event, dx, dy);
    }

    @Override
    public boolean mouseReleased(MouseButtonEvent event) {
        return controller.mouseReleased(event.x(), event.y(), button(event)) || super.mouseReleased(event);
    }
}
