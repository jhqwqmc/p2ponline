package cn.gtemc.p2ponline.adapter;

import com.mojang.blaze3d.systems.RenderSystem;
import net.minecraft.class_2960;
import net.minecraft.class_310;

final class SkinTexture {
    @SuppressWarnings("deprecation") // setShaderColor arrived in 1.17
    static void begin(class_2960 skin) {
        RenderSystem.color4f(1, 1, 1, 1);
        class_310.method_1551().method_1531().method_22813(skin);
        RenderSystem.enableBlend();
        RenderSystem.defaultBlendFunc();
    }

    static void end() {
        RenderSystem.disableBlend();
    }
}
