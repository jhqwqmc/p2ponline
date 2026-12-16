package cn.gtemc.p2ponline.adapter;

import net.minecraft.class_437;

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

    // Since 1.20.5 vanilla resets focus after init
    @Override
    protected void method_56131() {
        if (input == null) {
            super.method_56131();
        } else {
            method_25395(input);
        }
    }
}
