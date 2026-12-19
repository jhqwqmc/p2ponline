package cn.gtemc.p2ponline.adapter;

import cn.gtemc.p2ponline.client.MenuCanvas;
import cn.gtemc.p2ponline.client.MenuController;
import cn.gtemc.p2ponline.client.MenuView;
import cn.gtemc.p2ponline.client.RoomPanel;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiButton;
import net.minecraft.client.gui.GuiConnecting;
import net.minecraft.client.gui.GuiIngameMenu;
import net.minecraft.client.gui.GuiMainMenu;
import net.minecraft.client.gui.GuiMultiplayer;
import net.minecraft.client.gui.GuiScreen;
import net.minecraft.client.gui.GuiShareToLan;
import net.minecraft.client.gui.GuiTextField;
import net.minecraft.server.integrated.IntegratedServer;

public final class NativeScreen extends GuiScreen implements MenuView {
    private final GuiScreen parent;
    private final MenuController controller = new MenuController(this);
    private final MenuCanvas canvas = new HeadCanvas() {
        @Override
        public int width(String text) {
            return field_146289_q.func_78256_a(text);
        }

        @Override
        public void fill(int left, int top, int right, int bottom, int argb) {
            func_73734_a(left, top, right, bottom, argb);
        }

        @Override
        public void text(String text, int x, int y, int argb) {
            field_146289_q.func_211126_b(text, x, y, argb);
        }

        @Override
        protected void skinLayer(int x, int y, int size, int u, int textureHeight) {
            func_152125_a(x, y, u, 8, 8, 8, size, size, 64, textureHeight);
        }
    };
    private GuiTextField input;

    public NativeScreen(GuiScreen parent) {
        this.parent = parent;
    }

    public static NativeScreen settings(GuiScreen parent) {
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
        if (!(parent instanceof GuiIngameMenu)) return false;
        IntegratedServer server = Minecraft.func_71410_x().func_71401_C();
        return server != null && !server.func_71344_c();
    }

    @Override
    public void openLan() {
        if (needsLan()) {
            Minecraft.func_71410_x().func_147108_a(new GuiShareToLan(parent));
        }
    }

    @Override
    protected void func_73866_w_() {
        controller.init();
    }

    @Override
    public void func_195122_V_() {
        if (!controller.escape()) {
            back();
        }
    }

    @Override
    public void func_146281_b() {
        releaseInput();
    }

    @Override
    public boolean mouseScrolled(double amount) {
        return controller.scroll(amount) || super.mouseScrolled(amount);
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
        if ((keyCode == 257 || keyCode == 335) && input != null && input.func_146206_l()
                && controller.submit()) {
            return true;
        }
        return super.keyPressed(keyCode, scanCode, modifiers);
    }

    @Override
    public void func_73876_c() {
        if (input != null) {
            input.func_146178_a();
        }
        controller.tick();
    }

    @Override
    public void func_73863_a(int mouseX, int mouseY, float partialTicks) {
        func_146276_q_();
        // In 1.13 the child list routes input and the text field draws itself
        if (input != null) {
            input.func_195608_a(mouseX, mouseY, partialTicks);
        }
        controller.draw(canvas, field_146294_l, field_146295_m, mouseX, mouseY);
    }

    @Override
    public void clearButtons() {
        releaseInput();
        func_195073_a(null); // Clears focus before replacing widgets
        func_195072_d(false);
        field_146292_n.clear();
        field_195124_j.clear();
    }

    @Override
    public void clearButtonsKeepingInput() {
        if (getFocused() != input) {
            func_195073_a(null);
            func_195072_d(false);
        }
        field_146292_n.clear();
        field_195124_j.removeIf(child -> child != input);
    }

    @Override
    public void addInput(RoomPanel.Control control) {
        input = new GuiTextField(0, field_146289_q, field_146294_l / 2 + control.x,
                field_146295_m / 2 + control.y, control.width, control.height);
        input.func_146203_f(control.maxLength);
        input.func_146180_a(control.text);
        field_195124_j.add(input);
        func_195073_a(input);
        input.func_146195_b(true);
        field_146297_k.field_195559_v.func_197967_a(true);
    }

    @Override
    public String inputValue() {
        return input == null ? "" : input.func_146179_b();
    }

    private void releaseInput() {
        if (input == null) return;
        input.func_146195_b(false);
        field_146297_k.field_195559_v.func_197967_a(false);
        input = null;
    }

    @Override
    public void addButton(RoomPanel.Control control, Runnable action) {
        GuiButton button = new GuiButton(field_146292_n.size(),
                field_146294_l / 2 + control.x, field_146295_m / 2 + control.y,
                control.width, control.height, control.text) {
            @Override
            public void func_194829_a(double x, double y) {
                action.run();
            }
        };
        button.field_146124_l = control.enabled;
        func_189646_b(button);
        controller.track(control, button::func_146115_a);
    }

    @Override
    public boolean isCurrentMenu() {
        return Minecraft.func_71410_x().field_71462_r == this;
    }

    @Override
    public boolean showJoinPrompt() {
        Minecraft client = Minecraft.func_71410_x();
        if (!canConnect(client)) return false;
        GuiScreen previous = client.field_71462_r;
        while (previous instanceof NativeScreen) {
            previous = ((NativeScreen) previous).parent;
        }
        if (previous == null || previous instanceof GuiConnecting) return false;
        NativeScreen prompt = new NativeScreen(previous);
        client.func_147108_a(prompt);
        return prompt.isCurrentMenu();
    }

    @Override
    public boolean connectToWorld(int port) {
        Minecraft client = field_146297_k;
        // Constructing the connection screen unloads the current world
        if (port < 1 || port > 65535 || parent == null || !canConnect(client)) return false;
        GuiScreen current = client.field_71462_r;
        if (current != this && !(current instanceof GuiMainMenu) && !(current instanceof GuiMultiplayer)) {
            return false;
        }
        client.func_147108_a(new GuiConnecting(current == this ? parent : current, client, "127.0.0.1", port));
        return true;
    }

    @Override
    public String languageCode() {
        return Minecraft.func_71410_x().field_71474_y.field_74363_ab;
    }

    @Override
    public String readClipboard() {
        return field_146297_k.field_195559_v.func_197965_a();
    }

    @Override
    public void writeClipboard(String text) {
        field_146297_k.field_195559_v.func_197960_a(text);
    }

    @Override
    public void back() {
        field_146297_k.func_147108_a(parent);
    }
}
