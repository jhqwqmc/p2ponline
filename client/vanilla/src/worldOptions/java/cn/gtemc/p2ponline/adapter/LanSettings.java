package cn.gtemc.p2ponline.adapter;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.AbstractContainerWidget;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.WorldOptionsScreen;

// Only the P2P shortcut scrolls World Options to Multiplayer
final class LanSettings extends WorldOptionsScreen {
    private LanSettings(Screen parent) {
        super(parent, Minecraft.getInstance().level);
    }

    static Screen create(Screen parent) {
        return new LanSettings(parent);
    }

    @Override
    protected void init() {
        super.init();
        for (var child : children()) {
            if (child instanceof AbstractContainerWidget area) {
                for (var option : area.children()) {
                    if (option instanceof EditBox port) {
                        // The 26-pixel gap leaves room for the title above the port field
                        area.setScrollAmount(area.scrollAmount() + port.getY() - area.getY() - 26);
                        return;
                    }
                }
            }
        }
    }
}
