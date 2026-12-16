package cn.gtemc.p2ponline.adapter;

import net.minecraft.class_437;

// Since 1.20.2 vanilla draws the background before the widgets
final class PanelScreen extends GraphicsScreen {
    PanelScreen(class_437 parent) {
        super(parent);
    }

    @Override
    public boolean method_25401(double mouseX, double mouseY, double horizontal, double vertical) {
        return controller.scroll(vertical) || super.method_25401(mouseX, mouseY, horizontal, vertical);
    }

    @Override
    public void method_25393() {
        controller.tick();
    }
}
