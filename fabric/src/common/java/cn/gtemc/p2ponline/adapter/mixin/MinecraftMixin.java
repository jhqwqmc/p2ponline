package cn.gtemc.p2ponline.adapter.mixin;

import cn.gtemc.p2ponline.adapter.NativeScreen;
import cn.gtemc.p2ponline.client.WorldRooms;
import net.minecraft.class_1132;
import net.minecraft.class_310;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(value = class_310.class, remap = false)
abstract class MinecraftMixin {
    @Inject(method = "method_1574()V", at = @At("TAIL"))
    private void p2ponline$observeLan(CallbackInfo ci) {
        WorldRooms.tickJoin();
        class_1132 server = ((class_310) (Object) this).method_1576();
        if (server == null || !server.method_3860()) {
            WorldRooms.observe(null, 0);
            return;
        }
        NativeScreen.observeLan(server, server.method_3756());
    }
}
