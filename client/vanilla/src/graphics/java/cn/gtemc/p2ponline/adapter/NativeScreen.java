package cn.gtemc.p2ponline.adapter;

import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.PlayerFaceRenderer;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.multiplayer.PlayerInfo;

public final class NativeScreen extends SrgScreen {
    public NativeScreen(Screen parent) {
        super(parent);
    }

    @Override
    public boolean m_6050_(double x, double y, double vertical) {
        return controller.scroll(vertical) || super.m_6050_(x, y, vertical);
    }

    @Override
    public void m_86600_() {
        controller.tick();
        if (input != null) {
            input.m_94120_();
        }
    }

    @Override
    public void m_88315_(GuiGraphics graphics, int x, int y, float delta) {
        m_280273_(graphics);
        super.m_88315_(graphics, x, y, delta);
        drawOverlay(new Canvas() {
            @Override
            public void fill(int left, int top, int right, int bottom, int argb) {
                graphics.m_280509_(left, top, right, bottom, argb);
            }

            @Override
            public void text(String text, int x, int y, int argb) {
                graphics.m_280056_(f_96547_, text, x, y, argb, false);
            }

            @Override
            void drawHead(PlayerInfo player, int x, int y, int size) {
                PlayerFaceRenderer.m_280354_(graphics, player.m_105337_(), x, y, size);
            }
        }, x, y);
    }
}
