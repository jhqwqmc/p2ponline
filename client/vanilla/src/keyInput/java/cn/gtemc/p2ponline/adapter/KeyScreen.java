package cn.gtemc.p2ponline.adapter;

import cn.gtemc.p2ponline.client.MenuController;
import cn.gtemc.p2ponline.client.MenuView;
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

    @Override
    public boolean keyPressed(KeyEvent event) {
        if (event.isConfirmation() && submitCode()) return true;
        return super.keyPressed(event);
    }

    @Override
    public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
        return controller.mousePressed(event.x(), event.y(), event.button())
                || super.mouseClicked(event, doubleClick);
    }

    @Override
    public boolean mouseDragged(MouseButtonEvent event, double dx, double dy) {
        return controller.mouseDragged(event.x(), event.y(), event.button()) || super.mouseDragged(event, dx, dy);
    }

    @Override
    public boolean mouseReleased(MouseButtonEvent event) {
        return controller.mouseReleased(event.x(), event.y(), event.button()) || super.mouseReleased(event);
    }
}
