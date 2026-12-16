package cn.gtemc.p2ponline.adapter;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;

final class ScreenSwitch {
    private ScreenSwitch() {
    }

    static Screen current() {
        return Minecraft.getInstance().gui.screen();
    }

    static void show(Screen screen) {
        Minecraft.getInstance().gui.setScreen(screen);
    }
}
