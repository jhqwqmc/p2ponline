package cn.gtemc.p2ponline.adapter;

import net.minecraft.class_339;
import net.minecraft.class_437;

abstract class WidgetScreen extends ComponentScreen {
    WidgetScreen(class_437 parent) {
        super(parent);
    }

    @Override
    protected void removeWidgets() {
        field_22786.clear();
        field_22791.clear();
    }

    @Override
    protected void register(class_339 widget) {
        method_25411(widget);
    }

    @Override
    protected void unregister(class_339 widget) {
        field_22786.remove(widget);
        field_22791.remove(widget);
    }
}
