package cn.gtemc.p2ponline.adapter;

import net.minecraftforge.client.ConfigScreenHandler.ConfigScreenFactory;
import net.minecraftforge.client.event.ScreenEvent.Init.Post;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.fml.ModLoadingContext;

public final class ClientHook {
    private ClientHook() {
    }

    public static void install(ModLoadingContext context) {
        context.registerExtensionPoint(ConfigScreenFactory.class,
                () -> new ConfigScreenFactory((client, parent) -> NativeScreen.settings(parent)));
        TickEvent.ClientTickEvent.Post.BUS.addListener(event -> LanWorlds.tick());
        Post.BUS.addListener(event -> {
            var button = NativeScreen.launcher(event.getScreen());
            if (button != null) {
                event.addListener(button);
            }
        });
    }
}
