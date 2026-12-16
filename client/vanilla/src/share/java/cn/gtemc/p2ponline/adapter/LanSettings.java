package cn.gtemc.p2ponline.adapter;

import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.ShareToLanScreen;

final class LanSettings {
    private LanSettings() {
    }

    static Screen create(Screen parent) {
        return new ShareToLanScreen(parent);
    }
}
