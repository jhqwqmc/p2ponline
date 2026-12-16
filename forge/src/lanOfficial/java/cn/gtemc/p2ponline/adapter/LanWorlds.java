package cn.gtemc.p2ponline.adapter;

import cn.gtemc.p2ponline.client.WorldRooms;
import net.minecraft.client.Minecraft;

final class LanWorlds {
    private LanWorlds() {
    }

    static void tick() {
        WorldRooms.tickJoin();
        var server = Minecraft.getInstance().getSingleplayerServer();
        if (server == null || !server.isPublished()) {
            WorldRooms.observe(null, 0);
            return;
        }
        NativeScreen.observeLan(server, server.getPort());
    }
}
