package cn.gtemc.p2ponline.adapter;

import net.minecraftforge.client.ConfigScreenHandler.ConfigScreenFactory;
import net.minecraftforge.client.event.ScreenEvent.Init.Post;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.EventPriority;
import net.minecraftforge.fml.ModLoadingContext;

public final class ClientHook {
    private ClientHook() {
    }

    public static void install() {
        ModLoadingContext.get().registerExtensionPoint(ConfigScreenFactory.class,
                () -> new ConfigScreenFactory((client, parent) -> NativeScreen.settings(parent)));
        MinecraftForge.EVENT_BUS.addListener(EventPriority.NORMAL, false, TickEvent.ClientTickEvent.class, event -> {
            if (event.phase == TickEvent.Phase.END) {
                LanWorlds.tick();
            }
        });
        MinecraftForge.EVENT_BUS.addListener(EventPriority.NORMAL, false, Post.class, event -> {
            var button = NativeScreen.launcher(event.getScreen());
            if (button != null) {
                event.addListener(button);
            }
        });
    }
}
