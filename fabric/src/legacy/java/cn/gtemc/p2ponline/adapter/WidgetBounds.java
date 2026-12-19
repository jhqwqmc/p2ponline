package cn.gtemc.p2ponline.adapter;

import cn.gtemc.p2ponline.client.LauncherPlacement;
import net.minecraft.class_339;

final class WidgetBounds {
    private WidgetBounds() {
    }

    static void avoid(LauncherPlacement placement, class_339 widget) {
        // 1.14 and 1.15 expose only width. Placement assumes a full button row
        if (widget.visible) {
            placement.avoid(widget.x, widget.y, widget.getWidth(), 20);
        }
    }

    static void move(class_339 widget, LauncherPlacement placement) {
        widget.x = placement.x();
        widget.y = placement.y();
    }
}
