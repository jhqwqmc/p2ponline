package cn.gtemc.p2ponline.adapter;

import net.minecraft.class_437;

abstract class KeyboardScreen extends NativeScreen {
    KeyboardScreen(class_437 parent) {
        super(parent);
    }

    @Override
    public boolean method_25404(int key, int scanCode, int modifiers) {
        return submitInput(key, method_25399()) || super.method_25404(key, scanCode, modifiers);
    }

    @Override
    public boolean method_25402(double x, double y, int button) {
        return controller.mousePressed(x, y, button) || super.method_25402(x, y, button);
    }

    @Override
    public boolean method_25403(double x, double y, int button, double dx, double dy) {
        return controller.mouseDragged(x, y, button) || super.method_25403(x, y, button, dx, dy);
    }

    @Override
    public boolean method_25406(double x, double y, int button) {
        return controller.mouseReleased(x, y, button) || super.method_25406(x, y, button);
    }
}
