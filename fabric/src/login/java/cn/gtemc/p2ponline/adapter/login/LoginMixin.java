package cn.gtemc.p2ponline.adapter.login;

import cn.gtemc.p2ponline.client.LoginRead;
import io.netty.channel.ChannelHandlerContext;
import net.minecraft.class_2535;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(value = class_2535.class, remap = false)
abstract class LoginMixin {
    @Inject(method = "channelActive(Lio/netty/channel/ChannelHandlerContext;)V", at = @At("RETURN"), require = 0)
    private void p2ponline$observeLogin(ChannelHandlerContext context, CallbackInfo callback) {
        if (LoginRead.pending()) {
            LoginRead.attach(context.channel());
        }
    }
}
