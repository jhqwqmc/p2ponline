package cn.gtemc.p2ponline.forge;

import cpw.mods.fml.client.FMLClientHandler;
import cpw.mods.fml.client.GuiModList;
import cpw.mods.fml.common.FMLCommonHandler;
import cpw.mods.fml.common.Loader;
import cpw.mods.fml.common.Mod;
import cpw.mods.fml.common.ModMetadata;
import cpw.mods.fml.common.event.FMLInitializationEvent;
import cpw.mods.fml.common.eventhandler.EventPriority;
import cpw.mods.fml.common.eventhandler.SubscribeEvent;
import cpw.mods.fml.common.gameevent.TickEvent;
import net.minecraft.client.gui.FontRenderer;
import net.minecraft.client.gui.GuiButton;
import net.minecraft.client.gui.GuiTextField;
import net.minecraftforge.client.event.GuiScreenEvent;
import net.minecraftforge.common.MinecraftForge;

@Mod(modid = "p2ponline", useMetadata = true, acceptableRemoteVersions = "*",
        guiFactory = "cn.gtemc.p2ponline.forge.SettingsFactory")
public final class P2POnlineForge {
    @Mod.EventHandler
    public void init(FMLInitializationEvent event) {
        if (event.getSide().isClient()) {
            ClientEvents events = new ClientEvents();
            MinecraftForge.EVENT_BUS.register(events);
            FMLCommonHandler.instance().bus().register(events);
        }
    }

    public static final class ClientEvents {
        private final ModMetadata metadata = Loader.instance().getIndexedModList().get("p2ponline").getMetadata();
        private final String fallback = metadata.description;

        static FMLClientHandler fml() {
            return FMLClientHandler.instance();
        }

        static int buttonHeight(GuiButton button) {
            return button.func_154310_c();
        }

        static GuiTextField newInput(FontRenderer font, int x, int y, int width, int height) {
            return new GuiTextField(font, x, y, width, height);
        }

        // GuiModList caches descriptions during init
        @SubscribeEvent
        public void beforeInit(GuiScreenEvent.InitGuiEvent.Pre event) {
            if (event.gui instanceof GuiModList) {
                metadata.description = LegacyGui.description(fallback);
            }
        }

        @SubscribeEvent
        public void onTick(TickEvent.ClientTickEvent event) {
            if (event.phase == TickEvent.Phase.END) {
                LegacyWorlds.tick();
            }
        }

        @SuppressWarnings("unchecked")
        @SubscribeEvent(priority = EventPriority.LOWEST)
        public void onInit(GuiScreenEvent.InitGuiEvent.Post event) {
            LegacyGui.addLauncher(event.gui, event.buttonList);
        }

        @SubscribeEvent
        public void onClick(GuiScreenEvent.ActionPerformedEvent.Pre event) {
            if (LegacyGui.open(event.gui, event.button)) {
                event.setCanceled(true);
            }
        }
    }
}
