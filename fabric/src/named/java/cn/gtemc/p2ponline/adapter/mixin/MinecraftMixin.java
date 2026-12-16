package cn.gtemc.p2ponline.adapter.mixin;

import cn.gtemc.p2ponline.adapter.NativeScreen;
import cn.gtemc.p2ponline.client.WorldRooms;
import net.minecraft.client.Minecraft;
import net.minecraft.client.server.IntegratedServer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(value = Minecraft.class, remap = false)
abstract class MinecraftMixin {
    @Inject(method = "tick()V", at = @At("TAIL"))
    private void p2ponline$observeLan(CallbackInfo ci) {
        WorldRooms.tickJoin();
        IntegratedServer server = ((Minecraft) (Object) this).getSingleplayerServer();
        if (server == null || !server.isPublished()) {
            WorldRooms.observe(null, 0);
            return;
        }
        NativeScreen.observeLan(server, server.getPort());
    }
}
