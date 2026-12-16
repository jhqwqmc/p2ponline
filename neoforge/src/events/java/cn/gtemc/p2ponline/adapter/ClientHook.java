package cn.gtemc.p2ponline.adapter;

import cn.gtemc.p2ponline.client.WorldRooms;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.network.chat.Component;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.fml.ModContainer;
import net.neoforged.fml.loading.LoadingModList;
import net.neoforged.neoforge.client.event.ScreenEvent.Init.Post;
import net.neoforged.neoforge.common.NeoForge;

import java.util.function.Consumer;

public final class ClientHook {
    private ClientHook() {
    }

    public static void install(ModContainer container, Consumer<Runnable> registerTick) {
        SettingsFactory.register(container);
        NeoForge.EVENT_BUS.addListener(EventPriority.LOWEST, Post.class, event -> {
            var screen = event.getScreen();
            int notice = screen instanceof TitleScreen ? betaNoticeWidth() : 0;
            var button = NativeScreen.launcher(screen, null, notice);
            if (button != null) {
                event.addListener(button);
            }
        });
        registerTick.accept(ClientHook::tick);
    }

    private static int betaNoticeWidth() {
        var file = LoadingModList.get().getModFileById("neoforge");
        if (file == null || !file.versionString().contains("-beta")) return 0;
        var font = Minecraft.getInstance().font;
        return Math.max(font.width(Component.translatable("neoforge.update.beta.1", "", "")),
                font.width(Component.translatable("neoforge.update.beta.2")));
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
