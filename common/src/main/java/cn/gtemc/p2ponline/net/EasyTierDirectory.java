package cn.gtemc.p2ponline.net;

import cn.gtemc.p2ponline.net.NodeDirectory.Category;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

final class EasyTierDirectory {
    static final String AKKIO = "sh.akkio.cc:33355";
    static final String DREAMLIFE = "dreamlife.indevs.in:11010";
    private static final String TCP = "tcp://";
    private static final List<String> SIGNALS;

    static {
        List<String> signals = new ArrayList<>(RelayCatalog.EASYTIER);
        signals.add(TCP + DREAMLIFE);
        SIGNALS = Collections.unmodifiableList(signals);
    }

    private EasyTierDirectory() {
    }

    static List<String> bundled(Category kind) {
        if (kind == Category.STUN) return Stun.EASYTIER_SERVERS;
        return kind == Category.SIGNAL ? SIGNALS : RelayCatalog.EASYTIER;
    }
}
