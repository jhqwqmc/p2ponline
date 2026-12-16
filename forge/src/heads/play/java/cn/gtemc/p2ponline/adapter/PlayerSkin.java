package cn.gtemc.p2ponline.adapter;

import net.minecraft.client.Minecraft;
import net.minecraft.client.network.play.ClientPlayNetHandler;
import net.minecraft.client.network.play.NetworkPlayerInfo;
import net.minecraft.util.ResourceLocation;

final class PlayerSkin {
    static final int HEIGHT = 64;

    static ResourceLocation find(Minecraft client, String name) {
        ClientPlayNetHandler connection = client.func_147114_u();
        if (connection == null) return null;
        NetworkPlayerInfo player = connection.func_175104_a(name);
        return player == null ? null : player.func_178837_g();
    }
}
