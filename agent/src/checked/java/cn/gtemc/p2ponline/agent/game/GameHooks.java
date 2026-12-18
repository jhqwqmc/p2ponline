package cn.gtemc.p2ponline.agent.game;

import net.minecraft.class_310;

public final class GameHooks extends IntermediaryHooks {
    @Override
    public boolean modified() {
        // Minecraft.checkModStatus().shouldReportAsModified() since 1.18
        return class_310.method_24289().method_39029();
    }
}
