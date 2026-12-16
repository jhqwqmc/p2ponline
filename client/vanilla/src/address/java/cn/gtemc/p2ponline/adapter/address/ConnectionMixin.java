package cn.gtemc.p2ponline.adapter.address;

import cn.gtemc.p2ponline.client.GuestLog;
import net.minecraft.network.Connection;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(value = Connection.class, remap = false)
abstract class ConnectionMixin {
    @Inject(method = {"getLoggableAddress(Z)Ljava/lang/String;", "m_295656_(Z)Ljava/lang/String;"},
            at = @At("RETURN"), cancellable = true, require = 0)
    private void p2ponline$logAddress(boolean logIps, CallbackInfoReturnable<String> result) {
        String original = result.getReturnValue();
        String address = GuestLog.format(logIps, original);
        if (address != original) {
            result.setReturnValue(address);
        }
    }
}
