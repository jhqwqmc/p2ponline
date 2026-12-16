package cn.gtemc.p2ponline.adapter;

import cn.gtemc.p2ponline.client.LauncherPlacement;
import net.minecraft.class_339;

final class WidgetBounds {
    private WidgetBounds() {
    }

    static void avoid(LauncherPlacement placement, class_339 widget) {
        if (widget.field_22764) {
            placement.avoid(widget.method_46426(), widget.method_46427(),
                    widget.method_25368(), widget.method_25364());
        }
    }

    static void move(class_339 widget, LauncherPlacement placement) {
        widget.method_46421(placement.x());
        widget.method_46419(placement.y());
    }
}
