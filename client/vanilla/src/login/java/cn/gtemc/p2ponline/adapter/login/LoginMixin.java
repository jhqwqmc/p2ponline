package cn.gtemc.p2ponline.adapter.login;

import cn.gtemc.p2ponline.client.LoginRead;
import io.netty.channel.ChannelHandlerContext;
import net.minecraft.network.Connection;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(value = Connection.class, remap = false)
abstract class LoginMixin {
    @Inject(method = "channelActive(Lio/netty/channel/ChannelHandlerContext;)V", at = @At("RETURN"), require = 0)
    private void p2ponline$observeLogin(ChannelHandlerContext context, CallbackInfo callback) {
        if (LoginRead.pending()) {
            LoginRead.attach(context.channel());
        }
    }
}
