package cn.gtemc.p2ponline.adapter;

import net.minecraft.class_332;
import net.minecraft.class_437;
import net.minecraft.class_4587;
import net.minecraft.class_640;

final class PanelScreen extends WidgetScreen {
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
    public void method_25394(class_4587 matrices, int mouseX, int mouseY, float delta) {
        method_25420(matrices);
        super.method_25394(matrices, mouseX, mouseY, delta);
        controller.draw(new Canvas(field_22793) {
            @Override
            public void fill(int left, int top, int right, int bottom, int argb) {
                class_332.method_25294(matrices, left, top, right, bottom, argb);
            }

            @Override
            public void text(String text, int x, int y, int argb) {
                font.method_1729(matrices, text, x, y, argb);
            }

            @Override
            protected void drawHead(class_640 player, int x, int y, int size) {
                SkinTexture.begin(player.method_2968());
                class_332.method_25293(matrices, x, y, size, size, 8, 8, 8, 8, 64, 64);
                class_332.method_25293(matrices, x, y, size, size, 40, 8, 8, 8, 64, 64);
                SkinTexture.end();
            }
        }, field_22789, field_22790, mouseX, mouseY);
    }
}
