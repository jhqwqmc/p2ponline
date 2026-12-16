package cn.gtemc.p2ponline.adapter;

import net.minecraftforge.client.event.GuiScreenEvent.InitGuiEvent.Post;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.EventPriority;
import net.minecraftforge.fml.ModLoadingContext;
import net.minecraftforge.fmlclient.ConfigGuiHandler.ConfigGuiFactory;

public final class ClientHook {
    private ClientHook() {
    }

    public static void install() {
        ModLoadingContext.get().registerExtensionPoint(ConfigGuiFactory.class,
                () -> new ConfigGuiFactory((client, parent) -> NativeScreen.settings(parent)));
        MinecraftForge.EVENT_BUS.addListener(EventPriority.NORMAL, false, TickEvent.ClientTickEvent.class, event -> {
            if (event.phase == TickEvent.Phase.END) {
                LanWorlds.tick();
            }
        });
        MinecraftForge.EVENT_BUS.addListener(EventPriority.LOWEST, false, Post.class, event -> {
            var button = NativeScreen.launcher(event.getGui());
            if (button != null) {
                event.addWidget(button);
            }
        });
    }
}
