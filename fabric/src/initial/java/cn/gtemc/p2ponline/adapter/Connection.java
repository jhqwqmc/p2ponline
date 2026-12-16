package cn.gtemc.p2ponline.adapter;

import net.minecraft.class_310;
import net.minecraft.class_412;
import net.minecraft.class_437;
import net.minecraft.class_639;
import net.minecraft.class_642;

final class Connection {
    private Connection() {
    }

    static void join(class_310 client, class_437 parent, String address) {
        class_642 server = new class_642("P2P", address, class_642.class_8678.field_45611);
        class_412.method_36877(parent, client, class_639.method_2950(address), server, false, null);
    }
}
