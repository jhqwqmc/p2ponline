package cn.gtemc.p2ponline.adapter;

import cn.gtemc.p2ponline.client.LauncherPlacement;
import cn.gtemc.p2ponline.client.MenuCanvas;
import cn.gtemc.p2ponline.client.MenuController;
import cn.gtemc.p2ponline.client.MenuView;
import cn.gtemc.p2ponline.client.RoomPanel;
import cn.gtemc.p2ponline.client.WorldRooms;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.ConnectScreen;
import net.minecraft.client.gui.screens.PauseScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.ShareToLanScreen;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.client.gui.screens.multiplayer.JoinMultiplayerScreen;
import net.minecraft.client.multiplayer.PlayerInfo;

// Forge 1.17.1 through 1.20.4 and NeoForge 1.20.1 use SRG names
abstract class SrgScreen extends Screen implements MenuView {
    protected final MenuController controller = new MenuController(this);
    private final Screen parent;
    protected EditBox input;
    private int mouseX;
    private int mouseY;

    SrgScreen(Screen parent) {
        super(Widgets.label(RoomPanel.screenTitle(currentLanguage())));
        this.parent = parent;
    }

    public static NativeScreen settings(Screen parent) {
        NativeScreen screen = new NativeScreen(parent);
        screen.controller.openSettings();
        return screen;
    }

    public static void observeLan(Object server, int port) {
        Minecraft client = Minecraft.m_91087_();
        if (WorldRooms.observe(server, port, client.f_91080_)) {
            client.m_91152_(new NativeScreen(null));
        }
    }

    public static Button launcher(Screen parent) {
        LauncherPlacement.Scene scene;
        if (parent instanceof TitleScreen) {
            scene = LauncherPlacement.Scene.TITLE;
        } else if (parent instanceof JoinMultiplayerScreen) {
            scene = LauncherPlacement.Scene.MULTIPLAYER;
        } else if (parent instanceof PauseScreen) {
            if (Minecraft.m_91087_().m_91092_() == null && !WorldRooms.connected()) return null;
            scene = LauncherPlacement.Scene.PAUSE;
        } else {
            return null;
        }

        LauncherPlacement placement = new LauncherPlacement(parent.f_96543_, parent.f_96544_, scene);
        for (var child : parent.m_6702_()) {
            if (child instanceof AbstractWidget widget && widget.f_93624_) {
                Widgets.avoid(placement, widget);
            }
        }
        return Widgets.button(placement.x(), placement.y(), LauncherPlacement.WIDTH, LauncherPlacement.HEIGHT,
                "P2P", () -> launch(parent));
    }

    private static void launch(Screen parent) {
        Minecraft client = Minecraft.m_91087_();
        if (parent instanceof PauseScreen) {
            var server = client.m_91092_();
            if (server == null && !WorldRooms.connected()) return;
            if (server != null && server.m_6992_()) {
                WorldRooms.observe(server, server.m_7010_());
            }
        }
        client.m_91152_(new NativeScreen(parent));
    }

    private static boolean canConnect(Minecraft client) {
        return client != null && client.f_91073_ == null && client.m_91403_() == null
                && !client.m_91091_() && client.m_91400_();
    }

    @Override
    public final boolean needsLan() {
        if (!(parent instanceof PauseScreen)) return false;
        var server = Minecraft.m_91087_().m_91092_();
        return server != null && !server.m_6992_();
    }

    @Override
    public final void openLan() {
        if (needsLan()) {
            Minecraft.m_91087_().m_91152_(new ShareToLanScreen(parent));
        }
    }

    protected final void drawOverlay(MenuCanvas canvas, int x, int y) {
        mouseX = x;
        mouseY = y;
        controller.draw(canvas, f_96543_, f_96544_, x, y);
    }

    @Override
    protected void m_7856_() {
        controller.init();
    }

    @Override
    public void m_7379_() {
        if (!controller.escape()) {
            back();
        }
    }

    @Override
    public boolean m_6375_(double x, double y, int button) {
        return controller.mousePressed(x, y, button) || super.m_6375_(x, y, button);
    }

    @Override
    public boolean m_7979_(double x, double y, int button, double dx, double dy) {
        return controller.mouseDragged(x, y, button) || super.m_7979_(x, y, button, dx, dy);
    }

    @Override
    public boolean m_6348_(double x, double y, int button) {
        return controller.mouseReleased(x, y, button) || super.m_6348_(x, y, button);
    }

    @Override
    public boolean m_7933_(int key, int scanCode, int modifiers) {
        // Let focused buttons handle Enter and keypad Enter
        if ((key == 257 || key == 335) && input != null && m_7222_() == input
                && input.m_94204_() && controller.submit()) {
            return true;
        }
        return super.m_7933_(key, scanCode, modifiers);
    }

    @Override
    public void clearButtons() {
        m_7522_(null);
        m_169413_();
        input = null;
    }

    @Override
    public void clearButtonsKeepingInput() {
        if (m_7222_() instanceof Button) {
            m_7522_(null);
        }
        var widgets = m_6702_();
        for (int i = widgets.size() - 1; i >= 0; i--) {
            if (widgets.get(i) instanceof Button button) {
                m_169411_(button);
            }
        }
    }

    @Override
    public void addInput(RoomPanel.Control control) {
        input = new MenuInput(f_96547_, f_96543_ / 2 + control.x, f_96544_ / 2 + control.y,
                control, controller.inputLabel());
        m_142416_(input);
        m_7522_(input);
    }

    @Override
    public String inputValue() {
        return input == null ? "" : input.m_94155_();
    }

    @Override
    public boolean isCurrentMenu() {
        return Minecraft.m_91087_().f_91080_ == this;
    }

    @Override
    public boolean showJoinPrompt() {
        Minecraft client = Minecraft.m_91087_();
        if (!canConnect(client)) return false;
        Screen previous = client.f_91080_;
        while (previous instanceof SrgScreen menu) {
            previous = menu.parent;
        }
        if (previous == null || previous instanceof ConnectScreen) return false;
        NativeScreen prompt = new NativeScreen(previous);
        client.m_91152_(prompt);
        return prompt.isCurrentMenu();
    }

    @Override
    public boolean connectToWorld(int port) {
        Minecraft client = Minecraft.m_91087_();
        if (port < 1 || port > 65535 || parent == null || !canConnect(client)) return false;
        Screen current = client.f_91080_;
        if (current != this && !(current instanceof TitleScreen) && !(current instanceof JoinMultiplayerScreen)) {
            return false;
        }
        WorldConnection.start(current == this ? parent : current, client, "127.0.0.1:" + port);
        return true;
    }

    @Override
    public void addButton(RoomPanel.Control control, Runnable action) {
        Button button = Widgets.button(f_96543_ / 2 + control.x, f_96544_ / 2 + control.y,
                control.width, control.height, control.text, action);
        button.f_93623_ = control.enabled;
        m_7787_(button); // addWidget skips vanilla rendering
        // 1.17.1 lacks isHoveredOrFocused
        controller.track(control, () -> button.m_93696_() || button.m_5953_(mouseX, mouseY));
    }

    private static String currentLanguage() {
        return Minecraft.m_91087_().f_91066_.f_92075_;
    }

    @Override
    public String languageCode() {
        return currentLanguage();
    }

    @Override
    public String readClipboard() {
        return Minecraft.m_91087_().f_91068_.m_90876_();
    }

    @Override
    public void writeClipboard(String text) {
        Minecraft.m_91087_().f_91068_.m_90911_(text);
    }

    @Override
    public void back() {
        Minecraft.m_91087_().m_91152_(parent);
    }

    // Before 1.19.4 containers track focus separately and setFocused is protected
    private static final class MenuInput extends EditBox {
        MenuInput(Font font, int x, int y, RoomPanel.Control control, String label) {
            super(font, x, y, control.width, control.height, Widgets.label(label));
            m_94199_(control.maxLength);
            m_94144_(control.text);
            m_93692_(true);
        }
    }

    protected abstract class Canvas implements MenuCanvas {
        @Override
        public int width(String text) {
            return f_96547_.m_92895_(text);
        }

        @Override
        public final boolean playerHead(String name, int x, int y, int size) {
            var connection = Minecraft.m_91087_().m_91403_();
            if (connection == null) return false;
            var player = connection.m_104938_(name);
            if (player == null) return false;
            drawHead(player, x, y, size);
            return true;
        }

        abstract void drawHead(PlayerInfo player, int x, int y, int size);
    }
}
