package cn.gtemc.p2ponline.agent.game;

import cn.gtemc.p2ponline.forge.LegacyGui;
import cn.gtemc.p2ponline.forge.LegacyWorlds;
import net.minecraft.client.gui.GuiButton;
import net.minecraft.client.gui.GuiScreen;

import java.util.List;

public final class GameHooks extends NetworkHooks {
    @Override
    public void tick(Object minecraft) {
        LegacyWorlds.tick();
    }

    @SuppressWarnings("unchecked")
    @Override
    public Object launcher(Object screen, Object previous) {
        LegacyGui.addLauncher((GuiScreen) screen, (List<GuiButton>) previous);
        return null;
    }
}
