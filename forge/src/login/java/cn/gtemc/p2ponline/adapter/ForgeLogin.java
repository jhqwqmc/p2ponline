package cn.gtemc.p2ponline.adapter;

import cn.gtemc.p2ponline.client.LoginRead;
import io.netty.channel.Channel;
import net.minecraft.client.Minecraft;
import net.minecraft.network.NetworkManager;

final class ForgeLogin {
    private static boolean unavailable;

    private ForgeLogin() {
    }

    static void tick() {
        if (unavailable || !LoginRead.pending()) return;
        Minecraft client = Minecraft.func_71410_x();
        if (client == null || client.field_71441_e != null) return;
        Channel channel;
        try {
            NetworkManager manager = LoginScreen.manager(client.field_71462_r);
            if (manager == null) return;
            channel = manager.channel();
        } catch (IllegalAccessError | NoSuchFieldError | NoSuchMethodError unsupported) {
            // Vanilla handles login if the access transformer or Forge patch is missing
            unavailable = true;
            return;
        }
        LoginRead.attach(channel);
    }
}
