package cn.gtemc.p2ponline.adapter;

import cn.gtemc.p2ponline.client.MenuCanvas;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.PlayerFaceExtractor;
import net.minecraft.network.chat.Component;

abstract class LabelScreen extends KeyScreen {
    LabelScreen(Component title) {
        super(title);
    }

    static boolean widgetVisible(AbstractWidget widget) {
        return widget.visible;
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float delta) {
        super.extractRenderState(graphics, mouseX, mouseY, delta);
        graphics.nextStratum();
        controller.draw(new MenuCanvas() {
            @Override
            public boolean playerHead(String name, int x, int y, int size) {
                var info = NativeScreen.playerInfo(name);
                if (info == null) return false;
                PlayerFaceExtractor.extractRenderState(graphics, info.getSkin(), x, y, size);
                return true;
            }

            @Override
            public int width(String text) {
                return font.width(text);
            }

            @Override
            public void fill(int x, int y, int right, int bottom, int color) {
                graphics.fill(x, y, right, bottom, color);
            }

            @Override
            public void text(String text, int x, int y, int color) {
                graphics.text(font, text, x, y, color, false);
            }
        }, width, height, mouseX, mouseY);
    }
}
