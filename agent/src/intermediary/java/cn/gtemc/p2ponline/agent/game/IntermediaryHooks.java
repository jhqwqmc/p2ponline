package cn.gtemc.p2ponline.agent.game;

import cn.gtemc.p2ponline.adapter.NativeScreen;
import cn.gtemc.p2ponline.client.WorldRooms;
import net.minecraft.class_1132;
import net.minecraft.class_310;

abstract class IntermediaryHooks extends ScreenHooks {
    @Override
    public void tick(Object minecraft) {
        WorldRooms.tickJoin();
        class_1132 server = ((class_310) minecraft).method_1576();
        if (server == null || !server.method_3860()) {
            WorldRooms.observe(null, 0);
        } else {
            NativeScreen.observeLan(server, server.method_3756());
        }
    }
}
