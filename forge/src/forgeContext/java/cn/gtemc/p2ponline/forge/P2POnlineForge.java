package cn.gtemc.p2ponline.forge;

import cn.gtemc.p2ponline.adapter.ClientHook;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.javafmlmod.FMLJavaModLoadingContext;
import net.minecraftforge.fml.loading.FMLEnvironment;

@Mod("p2ponline")
public final class P2POnlineForge {
    public P2POnlineForge(FMLJavaModLoadingContext context) {
        if (FMLEnvironment.dist == Dist.CLIENT) {
            ClientHook.install(context);
        }
    }
}
