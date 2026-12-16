package cn.gtemc.p2ponline.adapter;

import net.minecraft.client.gui.screens.MultiplayerOptionsScreen;
import net.minecraft.client.gui.screens.Screen;

final class LanSettings {
    private LanSettings() {
    }

    static Screen create(Screen parent) {
        return new MultiplayerOptionsScreen(parent);
    }
}
