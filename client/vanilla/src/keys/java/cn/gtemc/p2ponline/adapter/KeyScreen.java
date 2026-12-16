package cn.gtemc.p2ponline.adapter;

import cn.gtemc.p2ponline.client.MenuController;
import cn.gtemc.p2ponline.client.MenuView;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

abstract class KeyScreen extends Screen implements MenuView {
    protected final MenuController controller = new MenuController(this);

    KeyScreen(Component title) {
        super(title);
    }

    abstract boolean submitCode();

    @Override
    public boolean keyPressed(int key, int scan, int modifiers) {
        if ((key == 257 || key == 335) && submitCode()) return true;
        return super.keyPressed(key, scan, modifiers);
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
}
