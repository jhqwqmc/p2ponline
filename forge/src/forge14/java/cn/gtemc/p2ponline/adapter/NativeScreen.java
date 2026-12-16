package cn.gtemc.p2ponline.adapter;

import cn.gtemc.p2ponline.client.MenuCanvas;
import cn.gtemc.p2ponline.client.MenuController;
import cn.gtemc.p2ponline.client.MenuView;
import cn.gtemc.p2ponline.client.RoomPanel;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.AbstractGui;
import net.minecraft.client.gui.screen.ConnectingScreen;
import net.minecraft.client.gui.screen.IngameMenuScreen;
import net.minecraft.client.gui.screen.MainMenuScreen;
import net.minecraft.client.gui.screen.MultiplayerScreen;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.gui.screen.ShareToLanScreen;
import net.minecraft.client.gui.widget.TextFieldWidget;
import net.minecraft.client.gui.widget.button.Button;
import net.minecraft.server.integrated.IntegratedServer;
import net.minecraft.util.text.StringTextComponent;

public final class NativeScreen extends Screen implements MenuView {
    private final Screen parent;
    private final MenuController controller = new MenuController(this);
    private final MenuCanvas canvas = new HeadCanvas() {
        @Override
        public int width(String text) {
            return font.func_78256_a(text);
        }

        @Override
        public void fill(int left, int top, int right, int bottom, int argb) {
            AbstractGui.fill(left, top, right, bottom, argb);
        }

        @Override
        public void text(String text, int x, int y, int argb) {
            font.func_211126_b(text, x, y, argb);
        }

        @Override
        protected void skinLayer(int x, int y, int size, int u, int textureHeight) {
            AbstractGui.blit(x, y, size, size, u, 8, 8, 8, 64, textureHeight);
        }
    };
    private TextFieldWidget input;

    public NativeScreen(Screen parent) {
        super(new StringTextComponent(RoomPanel.screenTitle(currentLanguage())));
        this.parent = parent;
    }

    public static NativeScreen settings(Screen parent) {
        NativeScreen screen = new NativeScreen(parent);
        screen.controller.openSettings();
        return screen;
    }

    private static boolean canConnect(Minecraft client) {
        return client != null && client.field_71441_e == null && client.func_147114_u() == null
                && client.func_71401_C() == null;
    }

    @Override
    public boolean needsLan() {
        if (!(parent instanceof IngameMenuScreen)) return false;
        IntegratedServer server = Minecraft.func_71410_x().func_71401_C();
        return server != null && !server.func_71344_c();
    }

    @Override
    public void openLan() {
        if (needsLan()) {
            Minecraft.func_71410_x().func_147108_a(new ShareToLanScreen(parent));
        }
    }

    @Override
    protected void init() {
        controller.init();
    }

    @Override
    public void onClose() {
        if (!controller.escape()) {
            back();
        }
    }

    @Override
    public void removed() {
        releaseInput();
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double amount) {
        return controller.scroll(amount) || super.mouseScrolled(mouseX, mouseY, amount);
    }

    @Override
    public boolean mouseClicked(double x, double y, int button) {
        return controller.mousePressed(x, y, button) || super.mouseClicked(x, y, button);
    }

    @Override
    public boolean mouseDragged(double x, double y, int button, double dx, double dy) {
        return controller.mouseDragged(x, y, button) || super.mouseDragged(x, y, button, dx, dy);
    }

    @Override
    public boolean mouseReleased(double x, double y, int button) {
        return controller.mouseReleased(x, y, button) || super.mouseReleased(x, y, button);
    }

    @Override
    public boolean keyPressed(int keyCode, int scanCode, int modifiers) {
        if ((keyCode == 257 || keyCode == 335) && input != null && input.isFocused()
                && controller.submit()) {
            return true;
        }
        return super.keyPressed(keyCode, scanCode, modifiers);
    }

    @Override
    public void tick() {
        if (input != null) {
            input.func_146178_a();
        }
        controller.tick();
    }

    @Override
    public void render(int mouseX, int mouseY, float partialTicks) {
        renderBackground();
        super.render(mouseX, mouseY, partialTicks);
        controller.draw(canvas, width, height, mouseX, mouseY);
    }

    @Override
    public void clearButtons() {
        releaseInput();
        setFocused(null);
        setDragging(false);
        buttons.clear();
        children.clear();
    }

    @Override
    public void clearButtonsKeepingInput() {
        if (getFocused() != input) {
            setFocused(null);
            setDragging(false);
        }
        buttons.removeIf(widget -> widget != input);
        children.removeIf(child -> child != input);
    }

    @Override
    public void addInput(RoomPanel.Control control) {
        input = new TextFieldWidget(font, width / 2 + control.x, height / 2 + control.y,
                control.width, control.height, controller.inputLabel());
        input.func_146203_f(control.maxLength);
        input.func_146180_a(control.text);
        addButton(input);
        setFocused(input);
        input.func_146195_b(true);
        minecraft.field_195559_v.func_197967_a(true);
    }

    @Override
    public String inputValue() {
        return input == null ? "" : input.func_146179_b();
    }

    private void releaseInput() {
        if (input == null) return;
        input.func_146195_b(false);
        minecraft.field_195559_v.func_197967_a(false);
        input = null;
    }

    @Override
    public void addButton(RoomPanel.Control control, Runnable action) {
        Button button = new Button(width / 2 + control.x, height / 2 + control.y,
                control.width, control.height, control.text, clicked -> action.run());
        button.active = control.enabled;
        children.add(button);
        controller.track(control, button::isHovered);
    }

    @Override
    public boolean isCurrentMenu() {
        return Minecraft.func_71410_x().field_71462_r == this;
    }

    @Override
    public boolean showJoinPrompt() {
        Minecraft client = Minecraft.func_71410_x();
        if (!canConnect(client)) return false;
        Screen previous = client.field_71462_r;
        while (previous instanceof NativeScreen) {
            previous = ((NativeScreen) previous).parent;
        }
        if (previous == null || previous instanceof ConnectingScreen) return false;
        NativeScreen prompt = new NativeScreen(previous);
        client.func_147108_a(prompt);
        return prompt.isCurrentMenu();
    }

    @Override
    public boolean connectToWorld(int port) {
        Minecraft client = minecraft;
        // Constructing the connection screen unloads the current world
        if (port < 1 || port > 65535 || parent == null || !canConnect(client)) return false;
        Screen current = client.field_71462_r;
        if (current != this && !(current instanceof MainMenuScreen) && !(current instanceof MultiplayerScreen)) {
            return false;
        }
        client.func_147108_a(new ConnectingScreen(current == this ? parent : current, client, "127.0.0.1", port));
        return true;
    }

    private static String currentLanguage() {
        return Minecraft.func_71410_x().field_71474_y.field_74363_ab;
    }

    @Override
    public String languageCode() {
        return currentLanguage();
    }

    @Override
    public String readClipboard() {
        return minecraft.field_195559_v.func_197965_a();
    }

    @Override
    public void writeClipboard(String text) {
        minecraft.field_195559_v.func_197960_a(text);
    }

    @Override
    public void back() {
        minecraft.func_147108_a(parent);
    }
}
