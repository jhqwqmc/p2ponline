package cn.gtemc.p2ponline.forge;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.FontRenderer;
import net.minecraft.client.gui.GuiButton;
import net.minecraft.client.gui.GuiMultiplayer;
import net.minecraft.client.gui.GuiScreen;
import net.minecraft.client.gui.GuiTextField;
import net.minecraft.client.multiplayer.ServerData;
import net.minecraft.nbt.NBTTagCompound;

final class LegacyPlatform {
    private LegacyPlatform() {
    }

    static int buttonHeight(GuiButton button) {
        return P2POnlineForge.ClientEvents.buttonHeight(button);
    }

    static GuiTextField newInput(FontRenderer font, int x, int y, int width, int height) {
        return P2POnlineForge.ClientEvents.newInput(font, x, y, width, height);
    }

    static LegacyGui.Launcher launcher(GuiScreen menu, int x, int y) {
        // The Forge ActionPerformed event handles clicks.
        return new LegacyGui.Launcher(x, y);
    }

    static void connect(Minecraft client, GuiScreen previous, int port) {
        // The NBT factory works across the 1.8.x ServerData constructor change
        NBTTagCompound entry = new NBTTagCompound();
        entry.func_74778_a("name", "P2P");
        entry.func_74778_a("ip", "127.0.0.1:" + port);
        ServerData server = ServerData.func_78837_a(entry);
        // Joining from the title screen skips FML setup in GuiMultiplayer
        if (!(previous instanceof GuiMultiplayer)) {
            P2POnlineForge.ClientEvents.fml().setupServerList();
        }
        P2POnlineForge.ClientEvents.fml().connectToServer(previous, server);
    }
}
