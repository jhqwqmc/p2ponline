package cn.gtemc.p2ponline.forge;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.FontRenderer;
import net.minecraft.client.gui.GuiButton;
import net.minecraft.client.gui.GuiScreen;
import net.minecraft.client.gui.GuiTextField;
import net.minecraft.client.multiplayer.GuiConnecting;

final class LegacyPlatform {
    private LegacyPlatform() {
    }

    static int buttonHeight(GuiButton button) {
        return LegacyWidgets.buttonHeight(button);
    }

    static GuiTextField newInput(FontRenderer font, int x, int y, int width, int height) {
        return LegacyWidgets.newInput(font, x, y, width, height);
    }

    static LegacyGui.Launcher launcher(GuiScreen menu, int x, int y) {
        return new LegacyGui.Launcher(x, y) {
            @Override
            public boolean func_146116_c(Minecraft client, int mouseX, int mouseY) {
                if (super.func_146116_c(client, mouseX, mouseY)) {
                    func_146113_a(client.func_147118_V());
                    LegacyGui.open(menu, this);
                }
                // Returning false hides the private button ID from the parent's actionPerformed.
                return false;
            }
        };
    }

    static void connect(Minecraft client, GuiScreen previous, int port) {
        client.func_147108_a(new GuiConnecting(previous, client, "127.0.0.1", port));
    }
}
