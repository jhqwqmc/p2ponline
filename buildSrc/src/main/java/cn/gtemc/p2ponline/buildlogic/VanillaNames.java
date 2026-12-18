package cn.gtemc.p2ponline.buildlogic;

import org.objectweb.asm.commons.Remapper;

import java.util.LinkedHashMap;
import java.util.Map;

final class VanillaNames {
    private final Remapper names;
    private final Map<String, String> hooks = new LinkedHashMap<>();

    private VanillaNames(Remapper names) {
        this.names = names;
    }

    static Map<String, String> hooks(String mc, Remapper names) {
        var result = new VanillaNames(names);
        var version = Runtime.Version.parse(mc);
        if (version.feature() >= 26) {
            result.official();
        } else if (version.interim() < 14) {
            result.legacy();
        } else {
            result.intermediary(version.interim(), version.update());
        }
        return result.hooks;
    }

    private void legacy() {
        String screen = "net/minecraft/client/gui/GuiScreen";
        minecraft("net/minecraft/client/Minecraft", "func_71407_l");
        screen(screen, "func_146280_a", null, "(Lnet/minecraft/client/Minecraft;II)V");
        hooks.put("buttons", names.mapFieldName(screen, "field_146292_n", "Ljava/util/List;"));
        connection("net/minecraft/network/NetworkManager", null);
    }

    private void intermediary(int minor, int patch) {
        String screen = "net/minecraft/class_437";
        minecraft("net/minecraft/class_310", "method_1574");
        // Before 1.16 resize delegates to init. In 1.21.11 both lost the client argument.
        boolean sizeOnly = minor > 21 || minor == 21 && patch >= 11;
        screen(screen, minor < 16 ? "init" : "method_25423", minor < 16 ? null : "method_25410",
                sizeOnly ? "(II)V" : "(Lnet/minecraft/class_310;II)V");
        hooks.put("button", names.map("net/minecraft/class_4185"));
        if (minor < 17) {
            add(screen, minor < 16 ? "addButton" : "method_25411", "net/minecraft/class_339");
        } else {
            add(screen, "method_37063", "net/minecraft/class_364");
        }
        boolean logAddress = minor > 20 || minor == 20 && patch >= 2;
        connection("net/minecraft/class_2535", logAddress ? "method_52909" : null);
    }

    private void official() {
        String screen = "net/minecraft/client/gui/screens/Screen";
        minecraft("net/minecraft/client/Minecraft", "tick");
        screen(screen, "init", "resize", "(II)V");
        hooks.put("button", names.map("net/minecraft/client/gui/components/Button"));
        add(screen, "addRenderableWidget", "net/minecraft/client/gui/components/events/GuiEventListener");
        connection("net/minecraft/network/Connection", "getLoggableAddress");
    }

    private void minecraft(String owner, String tick) {
        hooks.put("minecraft", names.map(owner));
        hooks.put("tick", names.mapMethodName(owner, tick, "()V"));
    }

    private void screen(String owner, String init, String resize, String desc) {
        hooks.put("screen", names.map(owner));
        hooks.put("init", names.mapMethodName(owner, init, desc));
        hooks.put("initDesc", names.mapMethodDesc(desc));
        if (resize != null) {
            hooks.put("resize", names.mapMethodName(owner, resize, desc));
        }
    }

    private void add(String owner, String method, String widget) {
        String desc = "(L" + widget + ";)L" + widget + ";";
        hooks.put("add", names.mapMethodName(owner, method, desc));
        hooks.put("addDesc", names.mapMethodDesc(desc));
    }

    private void connection(String owner, String address) {
        hooks.put("connection", names.map(owner));
        if (address != null) {
            hooks.put("address", names.mapMethodName(owner, address, "(Z)Ljava/lang/String;"));
        }
    }
}
