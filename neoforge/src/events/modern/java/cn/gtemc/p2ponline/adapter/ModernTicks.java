package cn.gtemc.p2ponline.adapter;

import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.common.NeoForge;

public final class ModernTicks {
    private ModernTicks() {
    }

    public static void install(Runnable tick) {
        NeoForge.EVENT_BUS.addListener(ClientTickEvent.Post.class, event -> tick.run());
    }
}
