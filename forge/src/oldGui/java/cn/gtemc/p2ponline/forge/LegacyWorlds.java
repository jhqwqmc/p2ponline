package cn.gtemc.p2ponline.forge;

import cn.gtemc.p2ponline.client.WorldRooms;
import net.minecraft.client.Minecraft;
import net.minecraft.server.integrated.IntegratedServer;

public final class LegacyWorlds {
    private LegacyWorlds() {
    }

    static IntegratedServer runningServer(Minecraft client) {
        // 1.8.x creates an IntegratedServer before a world opens
        return client.func_71387_A() ? client.func_71401_C() : null;
    }

    public static void tick() {
        WorldRooms.tickJoin();
        Minecraft client = Minecraft.func_71410_x();
        IntegratedServer server = runningServer(client);
        boolean published = client.field_71441_e != null && server != null && server.func_71344_c();
        // Legacy shareToLAN exposes the port only in LAN announcements
        if (!published) {
            WorldRooms.observe(null, 0);
        } else if (WorldRooms.observe(server, -1, client.field_71462_r)) {
            client.func_147108_a(new LegacyGui(null));
        }
    }
}
