package cn.gtemc.p2ponline.adapter;

import cn.gtemc.p2ponline.client.LauncherPlacement;
import cn.gtemc.p2ponline.client.WorldRooms;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screen.IngameMenuScreen;
import net.minecraft.client.gui.screen.MainMenuScreen;
import net.minecraft.client.gui.screen.MultiplayerScreen;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.gui.widget.Widget;
import net.minecraft.client.gui.widget.button.Button;
import net.minecraft.server.integrated.IntegratedServer;
import net.minecraft.util.text.StringTextComponent;
import net.minecraftforge.client.event.GuiScreenEvent;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.eventbus.api.EventPriority;
import net.minecraftforge.fml.ExtensionPoint;
import net.minecraftforge.fml.ModLoadingContext;

public final class ClientHook {
    private ClientHook() {
    }

    public static void install() {
        ModLoadingContext.get().registerExtensionPoint(ExtensionPoint.CONFIGGUIFACTORY,
                () -> (client, parent) -> NativeScreen.settings(parent));
        ClientTicks.install();
        MinecraftForge.EVENT_BUS.addListener(EventPriority.NORMAL, false,
                GuiScreenEvent.InitGuiEvent.Post.class, ClientHook::afterInit);
    }

    private static void afterInit(GuiScreenEvent.InitGuiEvent.Post event) {
        Screen screen = event.getGui();
        LauncherPlacement.Scene scene;
        if (screen instanceof MainMenuScreen) {
            scene = LauncherPlacement.Scene.TITLE;
        } else if (screen instanceof MultiplayerScreen) {
            scene = LauncherPlacement.Scene.MULTIPLAYER;
        } else if (screen instanceof IngameMenuScreen) {
            if (event.getWidgetList().isEmpty()) return; // F3+Esc hides the pause menu
            if (Minecraft.func_71410_x().func_71401_C() == null && !WorldRooms.connected()) return;
            scene = LauncherPlacement.Scene.PAUSE;
        } else {
            return;
        }

        LauncherPlacement placement = new LauncherPlacement(screen.field_230708_k_, screen.field_230709_l_, scene);
        for (Widget widget : event.getWidgetList()) {
            if (widget instanceof Launcher) return;
            if (widget.field_230694_p_) {
                placement.avoid(widget.field_230690_l_, widget.field_230691_m_,
                        widget.func_230998_h_(), widget.func_238483_d_());
            }
        }
        event.addWidget(new Launcher(screen, placement));
    }

    private static void open(Screen screen) {
        Minecraft client = Minecraft.func_71410_x();
        if (screen instanceof IngameMenuScreen) {
            IntegratedServer server = client.func_71401_C();
            if (server == null && !WorldRooms.connected()) return;
            if (server != null && server.func_71344_c()) {
                WorldRooms.observe(server, server.func_71215_F());
            }
        }
        client.func_147108_a(new NativeScreen(screen));
    }

    private static final class Launcher extends Button {
        Launcher(Screen screen, LauncherPlacement placement) {
            super(placement.x(), placement.y(), LauncherPlacement.WIDTH, LauncherPlacement.HEIGHT,
                    new StringTextComponent("P2P"), button -> open(screen));
        }
    }
}
