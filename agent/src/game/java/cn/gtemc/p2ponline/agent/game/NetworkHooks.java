package cn.gtemc.p2ponline.agent.game;

import cn.gtemc.p2ponline.agent.Hooks;
import cn.gtemc.p2ponline.client.GuestLog;
import cn.gtemc.p2ponline.client.LoginRead;
import io.netty.channel.ChannelHandlerContext;

abstract class NetworkHooks implements Hooks {
    @Override
    public void login(Object context) {
        if (LoginRead.pending()) LoginRead.attach(((ChannelHandlerContext) context).channel());
    }

    @Override
    public String address(String original, boolean logIps) {
        return GuestLog.format(logIps, original);
    }
}
