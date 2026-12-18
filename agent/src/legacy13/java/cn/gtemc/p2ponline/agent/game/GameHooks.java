package cn.gtemc.p2ponline.agent.game;

import cn.gtemc.p2ponline.adapter.NativeScreen;
import cn.gtemc.p2ponline.client.LauncherPlacement;
import cn.gtemc.p2ponline.client.WorldRooms;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiButton;
import net.minecraft.client.gui.GuiIngameMenu;
import net.minecraft.client.gui.GuiMainMenu;
import net.minecraft.client.gui.GuiMultiplayer;
import net.minecraft.client.gui.GuiScreen;
import net.minecraft.client.gui.IGuiEventListener;
import net.minecraft.server.integrated.IntegratedServer;

import java.util.List;

public final class GameHooks extends NetworkHooks {
    @Override
    public void tick(Object minecraft) {
        WorldRooms.tickJoin();
        Minecraft client = (Minecraft) minecraft;
        IntegratedServer server = client.func_71401_C();
        if (server == null || !server.func_71344_c()) {
            WorldRooms.observe(null, 0);
        } else if (WorldRooms.observe(server, server.func_71215_F(), client.field_71462_r)) {
            client.func_147108_a(new NativeScreen(null));
        }
    }

    @SuppressWarnings("unchecked")
    @Override
    public Object launcher(Object screen, Object previous) {
        GuiScreen menu = (GuiScreen) screen;
        LauncherPlacement.Scene scene;
        if (menu instanceof GuiMainMenu) {
            scene = LauncherPlacement.Scene.TITLE;
        } else if (menu instanceof GuiMultiplayer) {
            scene = LauncherPlacement.Scene.MULTIPLAYER;
        } else if (menu instanceof GuiIngameMenu) {
            if (Minecraft.func_71410_x().func_71401_C() == null && !WorldRooms.connected()) return null;
            scene = LauncherPlacement.Scene.PAUSE;
        } else {
            return null;
        }

        List<GuiButton> buttons = (List<GuiButton>) previous;
        LauncherPlacement placement = new LauncherPlacement(menu.field_146294_l, menu.field_146295_m, scene);
        for (GuiButton button : buttons) {
            if (button instanceof Launcher) return null;
            if (button.field_146125_m) {
                placement.avoid(button.field_146128_h, button.field_146129_i, button.func_146117_b(), 20);
            }
        }
        Launcher launcher = new Launcher(menu, placement);
        // GuiScreen.addButton registers both the renderer and the input listener in 1.13.
        buttons.add(launcher);
        ((List<IGuiEventListener>) menu.func_195074_b()).add(launcher);
        return null;
    }

    private static final class Launcher extends GuiButton {
        private final GuiScreen menu;

        Launcher(GuiScreen menu, LauncherPlacement placement) {
            super(0x503250, placement.x(), placement.y(), LauncherPlacement.WIDTH, LauncherPlacement.HEIGHT, "P2P");
            this.menu = menu;
        }

        @Override
        public void func_194829_a(double x, double y) {
            Minecraft client = Minecraft.func_71410_x();
            if (menu instanceof GuiIngameMenu) {
                IntegratedServer server = client.func_71401_C();
                if (server == null && !WorldRooms.connected()) return;
                if (server != null && server.func_71344_c()) {
                    WorldRooms.observe(server, server.func_71215_F());
                }
            }
            client.func_147108_a(new NativeScreen(menu));
        }
    }
}
