package cn.gtemc.p2ponline.client;

import io.netty.channel.Channel;

import java.util.concurrent.RejectedExecutionException;

public final class LoginRead {
    private LoginRead() {
    }

    public static boolean pending() {
        LoginAttempt attempt = WorldRooms.SESSION.login;
        return attempt != null && attempt.waiting();
    }

    public static void attach(Channel channel) {
        if (channel == null || !channel.isActive()) return;
        LoginAttempt attempt = WorldRooms.SESSION.login;
        if (attempt != null) {
            attempt.attach(channel.remoteAddress(), () -> resume(channel));
        }
    }

    private static void resume(Channel channel) {
        if (!channel.isActive()) return;
        try {
            channel.eventLoop().execute(() -> {
                // A queued clearReadPending can drop OP_READ while autoRead is on
                if (channel.isActive() && channel.config().isAutoRead()) {
                    channel.read();
                }
            });
        } catch (RejectedExecutionException closed) {
            // The player has left the connecting screen
        }
    }
}
