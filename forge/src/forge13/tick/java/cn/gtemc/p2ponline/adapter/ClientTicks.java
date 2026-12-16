package cn.gtemc.p2ponline.adapter;

import cn.gtemc.p2ponline.client.WorldRooms;
import net.minecraft.client.Minecraft;
import net.minecraft.server.integrated.IntegratedServer;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.eventbus.api.EventPriority;
import net.minecraftforge.fml.common.gameevent.TickEvent;

final class ClientTicks {
    private ClientTicks() {
    }

    static void install() {
        MinecraftForge.EVENT_BUS.addListener(EventPriority.NORMAL, false,
                TickEvent.ClientTickEvent.class, ClientTicks::tick);
    }

    private static void tick(TickEvent.ClientTickEvent event) {
        if (event.phase != TickEvent.Phase.END) return;
        WorldRooms.tickJoin();
        ForgeLogin.tick();
        Minecraft client = Minecraft.func_71410_x();
        IntegratedServer server = client.func_71401_C();
        if (server == null || !server.func_71344_c()) {
            WorldRooms.observe(null, 0);
        } else if (WorldRooms.observe(server, server.func_71215_F(), client.field_71462_r)) {
            client.func_147108_a(new NativeScreen(null));
        }
    }
}
