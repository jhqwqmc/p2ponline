package cn.gtemc.p2ponline.adapter;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import net.neoforged.fml.ModContainer;
import net.neoforged.neoforge.client.gui.IConfigScreenFactory;

final class SettingsFactory implements IConfigScreenFactory {
    static void register(ModContainer container) {
        container.registerExtensionPoint(IConfigScreenFactory.class, new SettingsFactory());
    }

    // NeoForge 20.5, 20.6 and early 21.0 betas pass Minecraft here
    public Screen createScreen(Minecraft minecraft, Screen parent) {
        return NativeScreen.settings(parent);
    }

    @Override
    public Screen createScreen(ModContainer container, Screen parent) {
        return NativeScreen.settings(parent);
    }
}
