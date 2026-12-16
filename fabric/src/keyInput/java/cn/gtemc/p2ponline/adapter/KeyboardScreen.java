package cn.gtemc.p2ponline.adapter;

import net.minecraft.class_11908;
import net.minecraft.class_11909;
import net.minecraft.class_437;

// Minecraft 1.21.9 moved key codes and modifiers into KeyEvent
abstract class KeyboardScreen extends NativeScreen {
    KeyboardScreen(class_437 parent) {
        super(parent);
    }

    @Override
    public boolean method_25404(class_11908 event) {
        return submitInput(event.comp_4795(), method_25399()) || super.method_25404(event);
    }

    @Override
    public boolean method_25402(class_11909 event, boolean doubleClick) {
        return controller.mousePressed(event.comp_4798(), event.comp_4799(), event.method_74245())
                || super.method_25402(event, doubleClick);
    }

    @Override
    public boolean method_25403(class_11909 event, double dx, double dy) {
        return controller.mouseDragged(event.comp_4798(), event.comp_4799(), event.method_74245())
                || super.method_25403(event, dx, dy);
    }

    @Override
    public boolean method_25406(class_11909 event) {
        return controller.mouseReleased(event.comp_4798(), event.comp_4799(), event.method_74245())
                || super.method_25406(event);
    }
}
