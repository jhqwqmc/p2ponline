package cn.gtemc.p2ponline.forge;

import net.minecraft.client.gui.FontRenderer;
import net.minecraft.client.gui.GuiButton;
import net.minecraft.client.gui.GuiTextField;

final class LegacyWidgets {
    private LegacyWidgets() {
    }

    static int buttonHeight(GuiButton button) {
        return 20; // No public height getter from 1.8 onwards.
    }

    static GuiTextField newInput(FontRenderer font, int x, int y, int width, int height) {
        return new GuiTextField(0, font, x, y, width, height);
    }
}
