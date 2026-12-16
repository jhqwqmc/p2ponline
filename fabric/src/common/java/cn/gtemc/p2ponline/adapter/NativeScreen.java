package cn.gtemc.p2ponline.adapter;

import cn.gtemc.p2ponline.client.LauncherPlacement;
import cn.gtemc.p2ponline.client.MenuCanvas;
import cn.gtemc.p2ponline.client.MenuController;
import cn.gtemc.p2ponline.client.MenuView;
import cn.gtemc.p2ponline.client.RoomPanel;
import cn.gtemc.p2ponline.client.WorldRooms;
import net.minecraft.class_1132;
import net.minecraft.class_310;
import net.minecraft.class_327;
import net.minecraft.class_339;
import net.minecraft.class_342;
import net.minecraft.class_364;
import net.minecraft.class_412;
import net.minecraft.class_4185;
import net.minecraft.class_433;
import net.minecraft.class_436;
import net.minecraft.class_437;
import net.minecraft.class_442;
import net.minecraft.class_500;
import net.minecraft.class_634;
import net.minecraft.class_640;

import java.util.List;

public abstract class NativeScreen extends class_437 implements MenuView {
    protected final MenuController controller = new MenuController(this);
    private final class_437 parent;
    protected class_342 input;

    protected NativeScreen(class_437 parent) {
        super(Buttons.text(RoomPanel.screenTitle(currentLanguage())));
        this.parent = parent;
    }

    public static NativeScreen settings(class_437 parent) {
        NativeScreen screen = new PanelScreen(parent);
        screen.controller.openSettings();
        return screen;
    }

    public static void observeLan(Object server, int port) {
        class_310 client = class_310.method_1551();
        if (WorldRooms.observe(server, port, client.field_1755)) {
            client.method_1507(new PanelScreen(null));
        }
    }

    public static class_4185 launcher(class_437 parent, int width, int height,
                                      List<? extends class_364> children, class_4185 previous) {
        LauncherPlacement.Scene scene;
        if (parent instanceof class_442) {
            scene = LauncherPlacement.Scene.TITLE;
        } else if (parent instanceof class_500) {
            scene = LauncherPlacement.Scene.MULTIPLAYER;
        } else if (parent instanceof class_433 && !children.isEmpty()) {
            // F3+Esc leaves the pause menu empty
            if (class_310.method_1551().method_1576() == null && !WorldRooms.connected()) return null;
            scene = LauncherPlacement.Scene.PAUSE;
        } else {
            return null;
        }

        LauncherPlacement placement = new LauncherPlacement(width, height, scene);
        boolean retained = false;
        for (class_364 child : children) {
            if (child == previous) {
                retained = true;
            } else if (child instanceof class_339) {
                WidgetBounds.avoid(placement, (class_339) child);
            }
        }
        if (retained && previous != null) {
            WidgetBounds.move(previous, placement);
            return previous;
        }
        return Buttons.create(placement.x(), placement.y(), LauncherPlacement.WIDTH, LauncherPlacement.HEIGHT,
                "P2P", () -> open(parent));
    }

    private static void open(class_437 parent) {
        class_310 client = class_310.method_1551();
        if (parent instanceof class_433) {
            class_1132 server = client.method_1576();
            if (server == null && !WorldRooms.connected()) return;
            if (server != null && server.method_3860()) {
                WorldRooms.observe(server, server.method_3756());
            }
        }
        client.method_1507(new PanelScreen(parent));
    }

    @Override
    public final boolean needsLan() {
        if (!(parent instanceof class_433)) return false;
        class_1132 server = class_310.method_1551().method_1576();
        return server != null && !server.method_3860();
    }

    @Override
    public final void openLan() {
        if (needsLan()) {
            class_310.method_1551().method_1507(new class_436(parent));
        }
    }

    protected final boolean submitInput(int key, class_364 focused) {
        // Let focused buttons handle Enter and keypad Enter
        return (key == 257 || key == 335) && input != null && input == focused && controller.submit();
    }

    protected final class_4185 widget(RoomPanel.Control control, Runnable action, int width, int height) {
        return Buttons.create(width / 2 + control.x, height / 2 + control.y,
                control.width, control.height, control.text, action);
    }

    protected final void attachInput(class_342 field, RoomPanel.Control control) {
        input = field;
        field.method_1880(control.maxLength);
        field.method_1852(control.text);
        KeyRepeat.enable(true);
    }

    protected final void resetInput() {
        if (input == null) return;
        input = null;
        KeyRepeat.enable(false);
    }

    @Override
    public final String inputValue() {
        return input == null ? "" : input.method_1882();
    }

    @Override
    public final boolean isCurrentMenu() {
        return class_310.method_1551().field_1755 == this;
    }

    @Override
    public final boolean showJoinPrompt() {
        class_310 client = class_310.method_1551();
        if (client == null || !canConnect(client)) return false;
        class_437 previous = client.field_1755;
        while (previous instanceof NativeScreen) {
            previous = ((NativeScreen) previous).parent;
        }
        if (previous == null || previous instanceof class_412) return false;
        PanelScreen prompt = new PanelScreen(previous);
        client.method_1507(prompt);
        return prompt.isCurrentMenu();
    }

    @Override
    public final boolean connectToWorld(int port) {
        if (port < 1 || port > 65535 || parent == null) return false;
        class_310 client = class_310.method_1551();
        if (client == null || !canConnect(client)) return false;
        class_437 current = client.field_1755;
        if (current != this && !(current instanceof class_442) && !(current instanceof class_500)) {
            return false;
        }
        Connection.join(client, current == this ? parent : current, "127.0.0.1:" + port);
        return true;
    }

    protected boolean canConnect(class_310 client) {
        return client.field_1687 == null && client.method_1562() == null
                && !client.method_1496() && client.method_1576() == null;
    }

    @Override
    public final void back() {
        class_310.method_1551().method_1507(parent);
    }

    private static String currentLanguage() {
        return class_310.method_1551().field_1690.field_1883;
    }

    @Override
    public final String languageCode() {
        return currentLanguage();
    }

    @Override
    public final String readClipboard() {
        return class_310.method_1551().field_1774.method_1460();
    }

    @Override
    public final void writeClipboard(String text) {
        class_310.method_1551().field_1774.method_1455(text);
    }

    protected abstract static class Canvas implements MenuCanvas {
        protected final class_327 font;

        protected Canvas(class_327 font) {
            this.font = font;
        }

        @Override
        public final int width(String text) {
            return font.method_1727(text);
        }

        @Override
        public final boolean playerHead(String name, int x, int y, int size) {
            class_634 connection = class_310.method_1551().method_1562();
            class_640 player = connection == null ? null : connection.method_2874(name);
            if (player == null) return false;
            drawHead(player, x, y, size);
            return true;
        }

        protected abstract void drawHead(class_640 player, int x, int y, int size);
    }
}
