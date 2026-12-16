package cn.gtemc.p2ponline.forge;

import net.minecraft.client.gui.FontRenderer;
import net.minecraft.client.gui.GuiButton;
import net.minecraft.client.gui.GuiTextField;
import net.minecraftforge.client.event.GuiScreenEvent;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.fml.client.FMLClientHandler;
import net.minecraftforge.fml.client.GuiModList;
import net.minecraftforge.fml.common.Loader;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.common.ModMetadata;
import net.minecraftforge.fml.common.event.FMLInitializationEvent;
import net.minecraftforge.fml.common.eventhandler.EventPriority;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import net.minecraftforge.fml.common.gameevent.TickEvent;

@Mod(modid = "p2ponline", useMetadata = true, clientSideOnly = true, acceptableRemoteVersions = "*",
        guiFactory = "cn.gtemc.p2ponline.forge.SettingsFactory")
public final class P2POnlineForge {
    @Mod.EventHandler
    public void init(FMLInitializationEvent event) {
        if (event.getSide().isClient()) {
            MinecraftForge.EVENT_BUS.register(new ClientEvents());
        }
    }

    public static final class ClientEvents {
        private final ModMetadata metadata = Loader.instance().getIndexedModList().get("p2ponline").getMetadata();
        private final String fallback = metadata.description;

        static FMLClientHandler fml() {
            return FMLClientHandler.instance();
        }

        static int buttonHeight(GuiButton button) {
            return 20; // No public button height getter
        }

        static GuiTextField newInput(FontRenderer font, int x, int y, int width, int height) {
            return new GuiTextField(0, font, x, y, width, height);
        }

        // GuiModList caches descriptions during init
        @SubscribeEvent
        public void beforeInit(GuiScreenEvent.InitGuiEvent.Pre event) {
            if (event.getGui() instanceof GuiModList) {
                metadata.description = LegacyGui.description(fallback);
            }
        }

        @SubscribeEvent
        public void onTick(TickEvent.ClientTickEvent event) {
            if (event.phase == TickEvent.Phase.END) {
                LegacyWorlds.tick();
            }
        }

        @SubscribeEvent(priority = EventPriority.LOWEST)
        public void onInit(GuiScreenEvent.InitGuiEvent.Post event) {
            LegacyGui.addLauncher(event.getGui(), event.getButtonList());
        }

        @SubscribeEvent
        public void onClick(GuiScreenEvent.ActionPerformedEvent.Pre event) {
            if (LegacyGui.open(event.getGui(), event.getButton())) {
                event.setCanceled(true);
            }
        }
    }
}
