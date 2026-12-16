package cn.gtemc.p2ponline.adapter;

import com.mojang.blaze3d.systems.RenderSystem;
import net.minecraft.class_2960;

final class SkinTexture {
    static void begin(class_2960 skin) {
        RenderSystem.setShaderColor(1, 1, 1, 1);
        RenderSystem.setShaderTexture(0, skin);
        RenderSystem.enableBlend();
        RenderSystem.defaultBlendFunc();
    }

    static void end() {
        RenderSystem.disableBlend();
    }
}
