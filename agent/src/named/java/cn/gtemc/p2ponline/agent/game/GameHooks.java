package cn.gtemc.p2ponline.agent.game;

import cn.gtemc.p2ponline.adapter.NativeScreen;
import cn.gtemc.p2ponline.client.WorldRooms;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.server.IntegratedServer;

public final class GameHooks extends NetworkHooks {
    @Override
    public boolean modified() {
        return Minecraft.checkModStatus().shouldReportAsModified();
    }

    @Override
    public void tick(Object minecraft) {
        WorldRooms.tickJoin();
        IntegratedServer server = ((Minecraft) minecraft).getSingleplayerServer();
        if (server == null || !server.isPublished()) {
            WorldRooms.observe(null, 0);
        } else {
            NativeScreen.observeLan(server, server.getPort());
        }
    }

    @Override
    public Object launcher(Object screen, Object previous) {
        return NativeScreen.launcher((Screen) screen, (Button) previous);
    }
}
