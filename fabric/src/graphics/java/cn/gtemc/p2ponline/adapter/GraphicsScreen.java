package cn.gtemc.p2ponline.adapter;

import net.minecraft.class_332;
import net.minecraft.class_437;
import net.minecraft.class_640;

// Minecraft 1.20 moved text drawing to the graphics context
abstract class GraphicsScreen extends WidgetScreen {
    GraphicsScreen(class_437 parent) {
        super(parent);
    }

    @Override
    public void method_25394(class_332 graphics, int mouseX, int mouseY, float delta) {
        super.method_25394(graphics, mouseX, mouseY, delta);
        controller.draw(new Canvas(field_22793) {
            @Override
            public void fill(int left, int top, int right, int bottom, int argb) {
                graphics.method_25294(left, top, right, bottom, argb);
            }

            @Override
            public void text(String text, int x, int y, int argb) {
                // 1.21.6 changed this overload to return void
                graphics.method_51433(font, text, x, y, argb, false);
            }

            @Override
            protected void drawHead(class_640 player, int x, int y, int size) {
                PlayerHeads.draw(graphics, player, x, y, size);
            }
        }, field_22789, field_22790, mouseX, mouseY);
    }
}
