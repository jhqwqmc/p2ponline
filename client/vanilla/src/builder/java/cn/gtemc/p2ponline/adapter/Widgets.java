package cn.gtemc.p2ponline.adapter;

import cn.gtemc.p2ponline.client.LauncherPlacement;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.Button;
import net.minecraft.network.chat.Component;

final class Widgets {
    private Widgets() {
    }

    static void avoid(LauncherPlacement placement, AbstractWidget widget) {
        placement.avoid(widget.m_252754_(), widget.m_252907_(), widget.m_5711_(), widget.m_93694_());
    }

    static Component label(String value) {
        return Component.m_237113_(value);
    }

    static Button button(int x, int y, int width, int height, String text, Runnable action) {
        return Button.m_253074_(label(text), button -> action.run())
                .m_252987_(x, y, width, height)
                .m_253136_();
    }
}
