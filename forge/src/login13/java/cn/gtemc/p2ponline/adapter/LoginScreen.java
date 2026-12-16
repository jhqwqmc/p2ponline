package cn.gtemc.p2ponline.adapter;

import net.minecraft.client.gui.GuiConnecting;
import net.minecraft.network.NetworkManager;

final class LoginScreen {
    private LoginScreen() {
    }

    static NetworkManager manager(Object screen) {
        return screen instanceof GuiConnecting ? ((GuiConnecting) screen).field_146371_g : null;
    }
}
