package cn.gtemc.p2ponline.adapter;

import cn.gtemc.p2ponline.client.LauncherPlacement;
import cn.gtemc.p2ponline.client.WorldRooms;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiButton;
import net.minecraft.client.gui.GuiIngameMenu;
import net.minecraft.client.gui.GuiMainMenu;
import net.minecraft.client.gui.GuiMultiplayer;
import net.minecraft.client.gui.GuiScreen;
import net.minecraft.server.integrated.IntegratedServer;
import net.minecraftforge.client.event.GuiScreenEvent;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.eventbus.api.EventPriority;
import net.minecraftforge.fml.ExtensionPoint;
import net.minecraftforge.fml.ModLoadingContext;
import net.minecraftforge.fml.client.gui.GuiButtonClickConsumer;

public final class ClientHook {
    private ClientHook() {
    }

    public static void install() {
        ModLoadingContext.get().registerExtensionPoint(ExtensionPoint.CONFIGGUIFACTORY,
                () -> (client, parent) -> NativeScreen.settings(parent));
        ClientTicks.install();
        MinecraftForge.EVENT_BUS.addListener(EventPriority.LOWEST, false,
                GuiScreenEvent.InitGuiEvent.Post.class, ClientHook::afterInit);
    }

    private static void afterInit(GuiScreenEvent.InitGuiEvent.Post event) {
        GuiScreen screen = event.getGui();
        LauncherPlacement.Scene scene;
        if (screen instanceof GuiMainMenu) {
            scene = LauncherPlacement.Scene.TITLE;
        } else if (screen instanceof GuiMultiplayer) {
            scene = LauncherPlacement.Scene.MULTIPLAYER;
        } else if (screen instanceof GuiIngameMenu) {
            if (Minecraft.func_71410_x().func_71401_C() == null && !WorldRooms.connected()) return;
            scene = LauncherPlacement.Scene.PAUSE;
        } else {
            return;
        }

        LauncherPlacement placement = new LauncherPlacement(screen.field_146294_l, screen.field_146295_m, scene);
        for (GuiButton button : event.getButtonList()) {
            if (button instanceof Launcher) return;
            if (button.field_146125_m) {
                // GuiButton height is protected
                placement.avoid(button.field_146128_h, button.field_146129_i, button.func_146117_b(), 20);
            }
        }
        event.addButton(new Launcher(screen, placement));
    }

    private static void open(GuiScreen screen) {
        Minecraft client = Minecraft.func_71410_x();
        if (screen instanceof GuiIngameMenu) {
            IntegratedServer server = client.func_71401_C();
            if (server == null && !WorldRooms.connected()) return;
            if (server != null && server.func_71344_c()) {
                WorldRooms.observe(server, server.func_71215_F());
            }
        }
        client.func_147108_a(new NativeScreen(screen));
    }

    private static final class Launcher extends GuiButtonClickConsumer {
        Launcher(GuiScreen screen, LauncherPlacement placement) {
            super(0x503250, placement.x(), placement.y(), LauncherPlacement.WIDTH, LauncherPlacement.HEIGHT,
                    "P2P", (x, y) -> open(screen));
        }
    }
}
