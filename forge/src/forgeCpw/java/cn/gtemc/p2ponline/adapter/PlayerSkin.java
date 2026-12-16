package cn.gtemc.p2ponline.adapter;

import net.minecraft.client.Minecraft;
import net.minecraft.client.entity.AbstractClientPlayer;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.util.ResourceLocation;

final class PlayerSkin {
    // 1.7.10 has 64x32 skins and only exposes skin textures on loaded players
    static final int HEIGHT = 32;

    static ResourceLocation find(Minecraft client, String name) {
        if (client.field_71441_e == null) return null;
        EntityPlayer player = client.field_71441_e.func_72924_a(name);
        return player instanceof AbstractClientPlayer ? ((AbstractClientPlayer) player).func_110306_p() : null;
    }
}
