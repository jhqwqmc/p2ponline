package cn.gtemc.p2ponline.adapter;

import net.minecraft.class_310;
import net.minecraft.class_412;
import net.minecraft.class_437;
import net.minecraft.class_642;

// The screen constructor starts the connection on 1.14 through 1.16
final class Connection {
    private Connection() {
    }

    static void join(class_310 client, class_437 parent, String address) {
        client.method_1507(new class_412(parent, client, new class_642("P2P", address, false)));
    }
}
