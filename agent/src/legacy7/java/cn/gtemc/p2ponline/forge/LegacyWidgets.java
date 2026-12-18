package cn.gtemc.p2ponline.forge;

import net.minecraft.client.gui.FontRenderer;
import net.minecraft.client.gui.GuiButton;
import net.minecraft.client.gui.GuiTextField;

final class LegacyWidgets {
    private LegacyWidgets() {
    }

    static int buttonHeight(GuiButton button) {
        return button.func_154310_c();
    }

    static GuiTextField newInput(FontRenderer font, int x, int y, int width, int height) {
        return new GuiTextField(font, x, y, width, height);
    }
}
