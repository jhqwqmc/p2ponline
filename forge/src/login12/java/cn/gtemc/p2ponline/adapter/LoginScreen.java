package cn.gtemc.p2ponline.adapter;

import net.minecraft.client.multiplayer.GuiConnecting;
import net.minecraft.network.NetworkManager;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import net.minecraftforge.fml.common.gameevent.TickEvent;
import net.minecraftforge.fml.relauncher.Side;

// The shared tick handler also targets releases before 1.12
@Mod.EventBusSubscriber(modid = "p2ponline", value = Side.CLIENT)
public final class LoginScreen {
    private LoginScreen() {
    }

    @SubscribeEvent
    public static void onTick(TickEvent.ClientTickEvent event) {
        if (event.phase == TickEvent.Phase.END) {
            ForgeLogin.tick();
        }
    }

    static NetworkManager manager(Object screen) {
        return screen instanceof GuiConnecting ? ((GuiConnecting) screen).field_146371_g : null;
    }
}
