package cn.gtemc.p2ponline.adapter;

import net.minecraft.client.gui.screen.ConnectingScreen;
import net.minecraft.network.NetworkManager;

final class LoginScreen {
    private LoginScreen() {
    }

    static NetworkManager manager(Object screen) {
        return screen instanceof ConnectingScreen ? ((ConnectingScreen) screen).field_146371_g : null;
    }
}
