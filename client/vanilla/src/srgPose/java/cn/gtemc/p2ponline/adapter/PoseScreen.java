package cn.gtemc.p2ponline.adapter;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.gui.GuiComponent;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.multiplayer.PlayerInfo;
import net.minecraft.client.renderer.GameRenderer;

abstract class PoseScreen extends SrgScreen {
    PoseScreen(Screen parent) {
        super(parent);
    }

    @Override
    public boolean m_6050_(double x, double y, double vertical) {
        return controller.scroll(vertical) || super.m_6050_(x, y, vertical);
    }

    protected final void drawOverlay(PoseStack graphics, int x, int y) {
        drawOverlay(new Canvas() {
            @Override
            public void fill(int left, int top, int right, int bottom, int argb) {
                GuiComponent.m_93172_(graphics, left, top, right, bottom, argb);
            }

            @Override
            public void text(String text, int x, int y, int argb) {
                f_96547_.m_92883_(graphics, text, x, y, argb);
            }

            @Override
            void drawHead(PlayerInfo player, int x, int y, int size) {
                // Through 1.19, draw the face and hat directly without PlayerFaceRenderer
                RenderSystem.m_157427_(GameRenderer::m_172817_);
                RenderSystem.m_157429_(1, 1, 1, 1);
                RenderSystem.m_157456_(0, player.m_105337_());
                GuiComponent.m_93160_(graphics, x, y, size, size, 8, 8, 8, 8, 64, 64);
                RenderSystem.m_69478_();
                try {
                    RenderSystem.m_69453_();
                    GuiComponent.m_93160_(graphics, x, y, size, size, 40, 8, 8, 8, 64, 64);
                } finally {
                    RenderSystem.m_69461_();
                }
            }
        }, x, y);
    }
}
