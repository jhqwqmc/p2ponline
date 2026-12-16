package cn.gtemc.p2ponline.adapter;

import net.minecraft.class_332;
import net.minecraft.class_437;

final class PanelScreen extends GraphicsScreen {
    PanelScreen(class_437 parent) {
        super(parent);
    }

    @Override
    public boolean method_25401(double mouseX, double mouseY, double amount) {
        return controller.scroll(amount) || super.method_25401(mouseX, mouseY, amount);
    }

    @Override
    public void method_25393() {
        if (input != null) {
            input.method_1865();
        }
        controller.tick();
    }

    @Override
    public void method_25394(class_332 graphics, int mouseX, int mouseY, float delta) {
        method_25420(graphics);
        super.method_25394(graphics, mouseX, mouseY, delta);
    }
}
