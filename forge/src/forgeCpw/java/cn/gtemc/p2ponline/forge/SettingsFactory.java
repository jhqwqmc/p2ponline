package cn.gtemc.p2ponline.forge;

import cpw.mods.fml.client.IModGuiFactory;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiScreen;

import java.util.Collections;
import java.util.Set;

public final class SettingsFactory implements IModGuiFactory {
    @Override
    public void initialize(Minecraft client) {
    }

    @Override
    public Set<RuntimeOptionCategoryElement> runtimeGuiCategories() {
        return Collections.emptySet();
    }

    @Override
    public Class<? extends GuiScreen> mainConfigGuiClass() {
        return LegacyGui.Settings.class;
    }

    @Override
    public RuntimeOptionGuiHandler getHandlerFor(RuntimeOptionCategoryElement element) {
        return null;
    }
}
