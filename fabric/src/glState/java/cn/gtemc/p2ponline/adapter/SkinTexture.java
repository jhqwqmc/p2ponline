package cn.gtemc.p2ponline.adapter;

import com.mojang.blaze3d.platform.GlStateManager;
import net.minecraft.class_2960;
import net.minecraft.class_310;

final class SkinTexture {
    static void begin(class_2960 skin) {
        GlStateManager.color4f(1, 1, 1, 1);
        class_310.method_1551().method_1531().method_4618(skin);
        GlStateManager.enableBlend();
        GlStateManager.blendFuncSeparate(GlStateManager.SourceFactor.SRC_ALPHA,
                GlStateManager.DestFactor.ONE_MINUS_SRC_ALPHA, GlStateManager.SourceFactor.ONE,
                GlStateManager.DestFactor.ZERO);
    }

    static void end() {
        GlStateManager.disableBlend();
    }
}
