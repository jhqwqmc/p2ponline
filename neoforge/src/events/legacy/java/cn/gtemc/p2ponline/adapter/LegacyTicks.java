package cn.gtemc.p2ponline.adapter;

import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.TickEvent;

public final class LegacyTicks {
    private LegacyTicks() {
    }

    public static void install(Runnable tick) {
        NeoForge.EVENT_BUS.addListener(TickEvent.ClientTickEvent.class, event -> {
            if (event.phase == TickEvent.Phase.END) {
                tick.run();
            }
        });
    }
}
