package cn.gtemc.p2ponline.forge;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiScreen;
import net.minecraftforge.fml.client.IModGuiFactory;

import java.util.Collections;
import java.util.Set;

@SuppressWarnings("deprecation")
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

    // 1.11.2 uses these factory methods
    public boolean hasConfigGui() {
        return true;
    }

    public GuiScreen createConfigGui(GuiScreen parent) {
        return LegacyGui.settings(parent);
    }
}
