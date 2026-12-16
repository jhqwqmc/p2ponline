package cn.gtemc.p2ponline.adapter;

import cn.gtemc.p2ponline.client.WorldRooms;
import net.minecraft.client.Minecraft;

final class LanWorlds {
    private LanWorlds() {
    }

    static void tick() {
        WorldRooms.tickJoin();
        var server = Minecraft.m_91087_().m_91092_();
        if (server == null || !server.m_6992_()) {
            WorldRooms.observe(null, 0);
            return;
        }
        NativeScreen.observeLan(server, server.m_7010_());
    }
}
