package cn.gtemc.p2ponline.neoforge;

import cn.gtemc.p2ponline.adapter.ClientHook;
import cn.gtemc.p2ponline.adapter.LegacyTicks;
import cn.gtemc.p2ponline.adapter.ModernTicks;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.fml.ModContainer;
import net.neoforged.fml.common.Mod;
import net.neoforged.fml.loading.FMLEnvironment;
import net.neoforged.fml.loading.FMLLoader;

import java.util.function.Consumer;

@Mod("p2ponline")
public final class P2POnlineNeoForge {
    public P2POnlineNeoForge(ModContainer container) {
        if (FMLEnvironment.dist == Dist.CLIENT) {
            ClientHook.install(container, ticksFor(FMLLoader.versionInfo().neoForgeVersion()));
        }
    }

    static Consumer<Runnable> ticksFor(String version) {
        // 20.5.14-beta replaced TickEvent.ClientTickEvent with ClientTickEvent.Post
        return version.matches("20\\.5\\.(?:[0-9]|1[0-3])-beta") ? LegacyTicks::install : ModernTicks::install;
    }
}
