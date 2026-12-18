package cn.gtemc.p2ponline.agent.game;

import cn.gtemc.p2ponline.adapter.NativeScreen;
import net.minecraft.class_4185;
import net.minecraft.class_437;

abstract class ScreenHooks extends NetworkHooks {
    @Override
    public Object launcher(Object parent, Object previous) {
        class_437 screen = (class_437) parent;
        return NativeScreen.launcher(screen, screen.field_22789, screen.field_22790,
                screen.method_25396(), (class_4185) previous);
    }
}
