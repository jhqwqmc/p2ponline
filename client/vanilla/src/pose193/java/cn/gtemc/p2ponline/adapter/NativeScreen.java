package cn.gtemc.p2ponline.adapter;

import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.gui.screens.Screen;

public final class NativeScreen extends PoseScreen {
    public NativeScreen(Screen parent) {
        super(parent);
    }

    @Override
    public void m_86600_() {
        controller.tick();
        if (input != null) {
            input.m_94120_();
        }
    }

    @Override
    public void m_86412_(PoseStack graphics, int x, int y, float delta) {
        m_7333_(graphics);
        super.m_86412_(graphics, x, y, delta);
        drawOverlay(graphics, x, y);
    }
}
