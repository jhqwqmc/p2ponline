package cn.gtemc.p2ponline.agent.game;

import cn.gtemc.p2ponline.adapter.NativeScreen;
import net.minecraft.class_4185;
import net.minecraft.class_437;

abstract class ScreenHooks extends NetworkHooks {
    @Override
    public Object launcher(Object parent, Object previous) {
        class_437 screen = (class_437) parent;
        return NativeScreen.launcher(screen, screen.width, screen.height, screen.children(), (class_4185) previous);
    }
}
