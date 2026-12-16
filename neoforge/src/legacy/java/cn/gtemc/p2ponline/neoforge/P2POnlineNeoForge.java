package cn.gtemc.p2ponline.neoforge;

import cn.gtemc.p2ponline.adapter.ClientHook;
import cn.gtemc.p2ponline.adapter.LegacyTicks;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.fml.ModContainer;
import net.neoforged.fml.common.Mod;
import net.neoforged.fml.loading.FMLEnvironment;

@Mod("p2ponline")
public final class P2POnlineNeoForge {
    public P2POnlineNeoForge(ModContainer container) {
        if (FMLEnvironment.dist == Dist.CLIENT) {
            ClientHook.install(container, LegacyTicks::install);
        }
    }
}
