package cn.gtemc.p2ponline.adapter;

import cn.gtemc.p2ponline.client.MenuController;
import cn.gtemc.p2ponline.client.MenuView;
import cn.gtemc.p2ponline.client.RoomPanel;
import com.mojang.blaze3d.matrix.MatrixStack;
import net.minecraft.client.Minecraft;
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
    protected void func_231160_c_() {
        controller.init();
    }

    @Override
    public void func_231175_as__() {
        if (!controller.escape()) {
            back();
        }
    }

    @Override
    public void func_231164_f_() {
        releaseInput();
    }

    @Override
    public boolean func_231043_a_(double mouseX, double mouseY, double amount) {
        return controller.scroll(amount) || super.func_231043_a_(mouseX, mouseY, amount);
    }

    @Override
    public boolean func_231044_a_(double x, double y, int button) {
        return controller.mousePressed(x, y, button) || super.func_231044_a_(x, y, button);
    }

    @Override
    public boolean func_231045_a_(double x, double y, int button, double dx, double dy) {
        return controller.mouseDragged(x, y, button) || super.func_231045_a_(x, y, button, dx, dy);
    }

    @Override
    public boolean func_231048_c_(double x, double y, int button) {
        return controller.mouseReleased(x, y, button) || super.func_231048_c_(x, y, button);
    }

    @Override
    public boolean func_231046_a_(int keyCode, int scanCode, int modifiers) {
        if ((keyCode == 257 || keyCode == 335) && input != null && input.func_230999_j_()
                && controller.submit()) {
            return true;
        }
        return super.func_231046_a_(keyCode, scanCode, modifiers);
    }

    @Override
    public void func_231023_e_() {
        if (input != null) {
            input.func_146178_a();
        }
        controller.tick();
    }

    @Override
    public void func_230430_a_(MatrixStack pose, int mouseX, int mouseY, float partialTicks) {
        func_230446_a_(pose);
        super.func_230430_a_(pose, mouseX, mouseY, partialTicks);
        controller.draw(new HeadCanvas() {
            @Override
            public int width(String text) {
                return field_230712_o_.func_78256_a(text);
            }

            @Override
            public void fill(int left, int top, int right, int bottom, int argb) {
                func_238467_a_(pose, left, top, right, bottom, argb);
            }

            @Override
            public void text(String text, int x, int y, int argb) {
                field_230712_o_.func_238421_b_(pose, text, x, y, argb);
            }

            @Override
            protected void skinLayer(int x, int y, int size, int u, int textureHeight) {
                func_238466_a_(pose, x, y, size, size, u, 8, 8, 8, 64, textureHeight);
            }
        }, field_230708_k_, field_230709_l_, mouseX, mouseY);
    }

    @Override
    public void clearButtons() {
        releaseInput();
        func_231035_a_(null); // Clears focus before replacing widgets
        func_231037_b__(false);
        field_230710_m_.clear();
        field_230705_e_.clear();
    }

    @Override
    public void clearButtonsKeepingInput() {
        if (func_241217_q_() != input) {
            func_231035_a_(null);
            func_231037_b__(false);
        }
        field_230710_m_.removeIf(widget -> widget != input);
        field_230705_e_.removeIf(child -> child != input);
    }

    @Override
    public void addInput(RoomPanel.Control control) {
        input = new TextFieldWidget(field_230712_o_, field_230708_k_ / 2 + control.x,
                field_230709_l_ / 2 + control.y, control.width, control.height,
                new StringTextComponent(controller.inputLabel()));
        input.func_146203_f(control.maxLength);
        input.func_146180_a(control.text);
        func_230480_a_(input);
        func_231035_a_(input);
        input.func_146195_b(true);
        field_230706_i_.field_195559_v.func_197967_a(true);
    }

    @Override
    public String inputValue() {
        return input == null ? "" : input.func_146179_b();
    }

    private void releaseInput() {
        if (input == null) return;
        input.func_146195_b(false);
        field_230706_i_.field_195559_v.func_197967_a(false);
        input = null;
    }

    @Override
    public void addButton(RoomPanel.Control control, Runnable action) {
        Button button = new Button(field_230708_k_ / 2 + control.x, field_230709_l_ / 2 + control.y,
                control.width, control.height, new StringTextComponent(control.text), clicked -> action.run());
        button.field_230693_o_ = control.enabled;
        func_230481_d_(button); // input without a second render pass
        controller.track(control, button::func_230449_g_);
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
        Minecraft client = field_230706_i_;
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
        return field_230706_i_.field_195559_v.func_197965_a();
    }

    @Override
    public void writeClipboard(String text) {
        field_230706_i_.field_195559_v.func_197960_a(text);
    }

    @Override
    public void back() {
        field_230706_i_.func_147108_a(parent);
    }
}
