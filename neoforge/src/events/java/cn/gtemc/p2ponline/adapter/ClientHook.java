package cn.gtemc.p2ponline.adapter;

import cn.gtemc.p2ponline.client.WorldRooms;
import net.minecraft.client.Minecraft;
import net.neoforged.fml.ModContainer;
import net.neoforged.neoforge.client.event.ScreenEvent.Init.Post;
import net.neoforged.neoforge.common.NeoForge;

import java.util.function.Consumer;

public final class ClientHook {
    private ClientHook() {
    }

    public static void install(ModContainer container, Consumer<Runnable> registerTick) {
        SettingsFactory.register(container);
        NeoForge.EVENT_BUS.addListener(Post.class, event -> {
            var button = NativeScreen.launcher(event.getScreen());
            if (button != null) {
                event.addListener(button);
            }
        });
        registerTick.accept(ClientHook::tick);
    }

    private static void tick() {
        WorldRooms.tickJoin();
        var server = Minecraft.getInstance().getSingleplayerServer();
        if (server == null || !server.isPublished()) {
            WorldRooms.observe(null, 0);
            return;
        }
        NativeScreen.observeLan(server, server.getPort());
    }
}
