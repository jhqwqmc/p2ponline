package cn.gtemc.p2ponline.adapter;

import net.minecraft.class_339;
import net.minecraft.class_437;

// Since 1.17 one call registers a widget for rendering, input and narration
abstract class WidgetScreen extends ComponentScreen {
    WidgetScreen(class_437 parent) {
        super(parent);
    }

    @Override
    protected void removeWidgets() {
        method_37067();
    }

    @Override
    protected void register(class_339 widget) {
        method_37063(widget);
    }

    @Override
    protected void unregister(class_339 widget) {
        method_37066(widget);
    }
}
