package cn.gtemc.p2ponline.adapter;

import cn.gtemc.p2ponline.client.LauncherPlacement;
import cn.gtemc.p2ponline.client.RoomPanel;
import cn.gtemc.p2ponline.client.WorldRooms;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.ConnectScreen;
import net.minecraft.client.gui.screens.PauseScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.client.gui.screens.multiplayer.JoinMultiplayerScreen;
import net.minecraft.client.multiplayer.PlayerInfo;
import net.minecraft.network.chat.Component;

public final class NativeScreen extends LabelScreen {
    private final Screen parent;
    private EditBox input;

    public NativeScreen(Screen parent) {
        super(Component.literal(RoomPanel.screenTitle(currentLanguage())));
        this.parent = parent;
    }

    static PlayerInfo playerInfo(String name) {
        var connection = Minecraft.getInstance().getConnection();
        return connection == null ? null : connection.getPlayerInfo(name);
    }

    public static NativeScreen settings(Screen parent) {
        NativeScreen screen = new NativeScreen(parent);
        screen.controller.openSettings();
        return screen;
    }

    public static void observeLan(Object server, int port) {
        if (WorldRooms.observe(server, port, ScreenSwitch.current())) {
            ScreenSwitch.show(new NativeScreen(null));
        }
    }

    public static Button launcher(Screen parent) {
        return launcher(parent, null);
    }

    public static Button launcher(Screen parent, Button previous) {
        return launcher(parent, previous, 0);
    }

    public static Button launcher(Screen parent, Button previous, int titleNoticeWidth) {
        LauncherPlacement.Scene scene;
        if (parent instanceof TitleScreen) {
            scene = LauncherPlacement.Scene.TITLE;
        } else if (parent instanceof JoinMultiplayerScreen) {
            scene = LauncherPlacement.Scene.MULTIPLAYER;
        } else if (parent instanceof PauseScreen pause && pause.showsPauseMenu()) {
            if (Minecraft.getInstance().getSingleplayerServer() == null && !WorldRooms.connected()) return null;
            scene = LauncherPlacement.Scene.PAUSE;
        } else {
            return null;
        }

        LauncherPlacement placement = new LauncherPlacement(parent.width, parent.height, scene);
        if (scene == LauncherPlacement.Scene.TITLE && titleNoticeWidth > 0) {
            placement.avoid(parent.width / 2 - titleNoticeWidth / 2, 4, titleNoticeWidth, 20);
        }
        boolean retained = false;
        for (var child : parent.children()) {
            if (child == previous) {
                retained = true;
            } else if (child instanceof AbstractWidget widget && widgetVisible(widget)) {
                placement.avoid(widget.getX(), widget.getY(), widget.getWidth(), widget.getHeight());
            }
        }
        if (retained && previous != null) {
            previous.setX(placement.x());
            previous.setY(placement.y());
            return previous;
        }
        return Button.builder(Component.literal("P2P"), btn -> launch(parent))
                .bounds(placement.x(), placement.y(), LauncherPlacement.WIDTH, LauncherPlacement.HEIGHT)
                .build();
    }

    private static void launch(Screen parent) {
        if (parent instanceof PauseScreen) {
            var server = Minecraft.getInstance().getSingleplayerServer();
            if (server == null && !WorldRooms.connected()) return;
            if (server != null && server.isPublished()) {
                WorldRooms.observe(server, server.getPort());
            }
        }
        ScreenSwitch.show(new NativeScreen(parent));
    }

    private static boolean canConnect(Minecraft client) {
        return client != null && client.level == null && client.getConnection() == null
                && !client.hasSingleplayerServer() && client.allowsMultiplayer();
    }

    @Override
    public boolean needsLan() {
        if (!(parent instanceof PauseScreen)) return false;
        var server = Minecraft.getInstance().getSingleplayerServer();
        return server != null && !server.isPublished();
    }

    @Override
    public void openLan() {
        if (needsLan()) {
            ScreenSwitch.show(LanSettings.create(parent));
        }
    }

    @Override
    protected void init() {
        controller.init();
    }

    @Override
    public void tick() {
        controller.tick();
    }

    @Override
    public void onClose() {
        if (!controller.escape()) {
            back();
        }
    }

    @Override
    boolean submitCode() {
        return input != null && input.isFocused() && controller.submit();
    }

    @Override
    public boolean mouseScrolled(double x, double y, double horizontal, double vertical) {
        return controller.scroll(vertical) || super.mouseScrolled(x, y, horizontal, vertical);
    }

    // Since 1.20.5 vanilla resets focus after init. 1.20.4 only has setInitialFocus(GuiEventListener)
    protected void setInitialFocus() {
        if (input != null) {
            setFocused(input);
        } else if (minecraft.getLastInputType().isKeyboard()) {
            for (var child : children()) {
                if (child instanceof Button button && button.active) {
                    setInitialFocus(button);
                    break;
                }
            }
        }
    }

    @Override
    public void clearButtons() {
        setFocused(null);
        clearWidgets();
        input = null;
    }

    @Override
    public void clearButtonsKeepingInput() {
        if (getFocused() instanceof Button) {
            setFocused(null);
        }
        var widgets = children();
        for (int i = widgets.size() - 1; i >= 0; i--) {
            if (widgets.get(i) instanceof Button button) {
                removeWidget(button);
            }
        }
    }

    @Override
    public void addInput(RoomPanel.Control control) {
        input = new EditBox(font, width / 2 + control.x, height / 2 + control.y,
                control.width, control.height, Component.literal(controller.inputLabel()));
        input.setMaxLength(control.maxLength);
        input.setValue(control.text);
        addRenderableWidget(input);
        setFocused(input);
    }

    @Override
    public String inputValue() {
        return input == null ? "" : input.getValue();
    }

    @Override
    public boolean isCurrentMenu() {
        return ScreenSwitch.current() == this;
    }

    @Override
    public boolean showJoinPrompt() {
        Minecraft client = Minecraft.getInstance();
        if (!canConnect(client)) return false;
        Screen previous = ScreenSwitch.current();
        while (previous instanceof NativeScreen menu) {
            previous = menu.parent;
        }
        if (previous == null || previous instanceof ConnectScreen) return false;
        NativeScreen prompt = new NativeScreen(previous);
        ScreenSwitch.show(prompt);
        return prompt.isCurrentMenu();
    }

    @Override
    public boolean connectToWorld(int port) {
        Minecraft client = Minecraft.getInstance();
        if (port < 1 || port > 65535 || parent == null || !canConnect(client)) return false;
        Screen current = ScreenSwitch.current();
        if (current != this && !(current instanceof TitleScreen) && !(current instanceof JoinMultiplayerScreen)) {
            return false;
        }
        WorldConnection.start(current == this ? parent : current, client, "127.0.0.1:" + port);
        return true;
    }

    @Override
    public void addButton(RoomPanel.Control control, Runnable action) {
        Button button = Button.builder(Component.literal(control.text), btn -> action.run())
                .bounds(width / 2 + control.x, height / 2 + control.y, control.width, control.height)
                .build();
        button.active = control.enabled;
        // MenuPainter draws the buttons. Vanilla still handles input and narration
        addWidget(button);
        controller.track(control, () -> button.isHovered() || button.isFocused());
    }

    private static String currentLanguage() {
        return Minecraft.getInstance().options.languageCode;
    }

    @Override
    public String languageCode() {
        return currentLanguage();
    }

    @Override
    public String readClipboard() {
        return Minecraft.getInstance().keyboardHandler.getClipboard();
    }

    @Override
    public void writeClipboard(String text) {
        Minecraft.getInstance().keyboardHandler.setClipboard(text);
    }

    @Override
    public void back() {
        ScreenSwitch.show(parent);
    }
}
