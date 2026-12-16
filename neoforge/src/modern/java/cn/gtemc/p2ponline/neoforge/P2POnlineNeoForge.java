package cn.gtemc.p2ponline.neoforge;

import cn.gtemc.p2ponline.adapter.ClientHook;
import cn.gtemc.p2ponline.adapter.ModernTicks;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.fml.ModContainer;
import net.neoforged.fml.common.Mod;

@Mod(value = "p2ponline", dist = Dist.CLIENT)
public final class P2POnlineNeoForge {
    public P2POnlineNeoForge(ModContainer container) {
        ClientHook.install(container, ModernTicks::install);
    }
}
