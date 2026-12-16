package cn.gtemc.p2ponline.adapter;

import cn.gtemc.p2ponline.client.LauncherPlacement;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.Button;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.TextComponent;

final class Widgets {
    private Widgets() {
    }

    static void avoid(LauncherPlacement placement, AbstractWidget widget) {
        placement.avoid(widget.f_93620_, widget.f_93621_, widget.m_5711_(), widget.m_93694_());
    }

    static Component label(String value) {
        return new TextComponent(value);
    }

    static Button button(int x, int y, int width, int height, String text, Runnable action) {
        return new Button(x, y, width, height, label(text), button -> action.run());
    }
}
