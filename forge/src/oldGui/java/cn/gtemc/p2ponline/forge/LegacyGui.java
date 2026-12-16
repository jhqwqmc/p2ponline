package cn.gtemc.p2ponline.forge;

import cn.gtemc.p2ponline.adapter.HeadCanvas;
import cn.gtemc.p2ponline.client.LauncherPlacement;
import cn.gtemc.p2ponline.client.MenuCanvas;
import cn.gtemc.p2ponline.client.MenuController;
import cn.gtemc.p2ponline.client.MenuView;
import cn.gtemc.p2ponline.client.RoomPanel;
import cn.gtemc.p2ponline.client.WorldRooms;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiButton;
import net.minecraft.client.gui.GuiIngameMenu;
import net.minecraft.client.gui.GuiMainMenu;
import net.minecraft.client.gui.GuiMultiplayer;
import net.minecraft.client.gui.GuiScreen;
import net.minecraft.client.gui.GuiShareToLan;
import net.minecraft.client.gui.GuiTextField;
import net.minecraft.client.multiplayer.GuiConnecting;
import net.minecraft.client.multiplayer.ServerData;
import net.minecraft.client.resources.I18n;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.server.integrated.IntegratedServer;
import org.lwjgl.input.Mouse;

import java.util.List;

// SRG names for Forge 1.7.10 through 1.12.2
class LegacyGui extends GuiScreen implements MenuView {
    private static final int P2P_ID = 0x503250;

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
            field_146289_q.func_78276_b(text, x, y, argb);
        }

        @Override
        protected void skinLayer(int x, int y, int size, int u, int textureHeight) {
            func_152125_a(x, y, u, 8, 8, 8, size, size, 64, textureHeight);
        }
    };
    private GuiTextField input;

    LegacyGui(GuiScreen parent) {
        this.parent = parent;
    }

    public static LegacyGui settings(GuiScreen parent) {
        return new Settings(parent);
    }

    static String description(String fallback) {
        String key = "p2ponline.description";
        String value = I18n.func_135052_a(key);
        return value.isEmpty() || key.equals(value) ? fallback : value;
    }

    static void addLauncher(GuiScreen menu, List<GuiButton> buttons) {
        LauncherPlacement.Scene scene;
        if (menu instanceof GuiMainMenu) {
            scene = LauncherPlacement.Scene.TITLE;
        } else if (menu instanceof GuiMultiplayer) {
            scene = LauncherPlacement.Scene.MULTIPLAYER;
        } else if (menu instanceof GuiIngameMenu) {
            if (LegacyWorlds.runningServer(Minecraft.func_71410_x()) == null && !WorldRooms.connected()) return;
            scene = LauncherPlacement.Scene.PAUSE;
        } else {
            return;
        }

        LauncherPlacement placement = new LauncherPlacement(menu.field_146294_l, menu.field_146295_m, scene);
        for (GuiButton button : buttons) {
            if (button instanceof Launcher) return;
            if (button.field_146125_m) {
                placement.avoid(button.field_146128_h, button.field_146129_i, button.func_146117_b(),
                        P2POnlineForge.ClientEvents.buttonHeight(button));
            }
        }
        buttons.add(new Launcher(placement.x(), placement.y()));
    }

    static boolean open(GuiScreen parent, GuiButton button) {
        if (!(button instanceof Launcher)) return false;
        Minecraft client = Minecraft.func_71410_x();
        if (parent instanceof GuiIngameMenu) {
            IntegratedServer server = LegacyWorlds.runningServer(client);
            if (server == null && !WorldRooms.connected()) return false;
            if (server != null && server.func_71344_c()) {
                WorldRooms.observe(server, -1);
            }
        }
        client.func_147108_a(new LegacyGui(parent));
        return true;
    }

    private static boolean canConnect(Minecraft client) {
        return client != null && client.field_71441_e == null && client.func_147114_u() == null
                && !client.func_71387_A();
    }

    @Override
    public boolean needsLan() {
        if (!(parent instanceof GuiIngameMenu)) return false;
        IntegratedServer server = LegacyWorlds.runningServer(Minecraft.func_71410_x());
        return server != null && !server.func_71344_c();
    }

    @Override
    public void openLan() {
        if (needsLan()) {
            Minecraft.func_71410_x().func_147108_a(new GuiShareToLan(parent));
        }
    }

    @Override
    public void func_73866_w_() { // initGui, including resizes
        controller.init();
    }

    @Override
    public void func_73876_c() { // updateScreen
        controller.tick();
        if (input != null) {
            input.func_146178_a(); // updateCursorCounter
        }
    }

    @Override
    public void func_73863_a(int mouseX, int mouseY, float partialTicks) {
        func_146276_q_();
        if (input != null) {
            input.func_146194_f(); // drawTextBox
        }
        controller.draw(canvas, field_146294_l, field_146295_m, mouseX, mouseY);
    }

    @Override
    public void func_146274_d() { // handleMouseInput
        int wheel = Mouse.getEventDWheel();
        // LWJGL 2 reports 120 units per wheel notch
        if (wheel == 0 || !controller.scroll(wheel / 120.0)) {
            super.func_146274_d();
        }
    }

    @Override
    protected void func_73864_a(int mouseX, int mouseY, int button) {
        if (controller.mousePressed(mouseX, mouseY, button)) return;
        if (input != null) {
            input.func_146192_a(mouseX, mouseY, button);
        }
        super.func_73864_a(mouseX, mouseY, button);
    }

    @Override
    protected void func_146273_a(int x, int y, int button, long elapsed) {
        if (!controller.mouseDragged(x, y, button)) {
            super.func_146273_a(x, y, button, elapsed);
        }
    }

    @Override
    protected void func_146286_b(int x, int y, int button) {
        if (!controller.mouseReleased(x, y, button)) {
            super.func_146286_b(x, y, button);
        }
    }

    @Override
    protected void func_146284_a(GuiButton button) { // actionPerformed
        if (button instanceof ControlButton && button.field_146124_l) {
            ((ControlButton) button).action.run();
        }
    }

    @Override
    protected void func_73869_a(char character, int keyCode) {
        if (keyCode == 1) { // LWJGL 2 Escape
            if (!controller.escape()) {
                back();
            }
        } else if (input != null) {
            if ((keyCode == 28 || keyCode == 156) && input.func_146206_l() && controller.submit()) return;
            input.func_146201_a(character, keyCode);
        }
    }

    @Override
    public void clearButtons() {
        field_146292_n.clear();
        if (input != null) {
            input.func_146195_b(false);
        }
        input = null;
    }

    @Override
    public void clearButtonsKeepingInput() {
        field_146292_n.clear(); // The text field is outside the button list
    }

    @Override
    public void addInput(RoomPanel.Control control) {
        input = P2POnlineForge.ClientEvents.newInput(field_146289_q, field_146294_l / 2 + control.x,
                field_146295_m / 2 + control.y, control.width, control.height);
        input.func_146203_f(control.maxLength);
        input.func_146180_a(control.text);
        input.func_146195_b(true); // setFocused
    }

    @Override
    public String inputValue() {
        return input == null ? "" : input.func_146179_b();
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
        while (previous instanceof LegacyGui) {
            previous = ((LegacyGui) previous).parent;
        }
        if (previous == null || previous instanceof GuiConnecting) return false;
        LegacyGui prompt = new LegacyGui(previous);
        client.func_147108_a(prompt);
        return prompt.isCurrentMenu();
    }

    @Override
    public boolean connectToWorld(int port) {
        Minecraft client = field_146297_k;
        // Connecting unloads the current world
        if (port < 1 || port > 65535 || parent == null || !canConnect(client)) return false;
        GuiScreen current = client.field_71462_r;
        if (current != this && !(current instanceof GuiMainMenu) && !(current instanceof GuiMultiplayer)) {
            return false;
        }
        GuiScreen previous = current == this ? parent : current;
        // The NBT factory works across the 1.8.x ServerData constructor change
        NBTTagCompound entry = new NBTTagCompound();
        entry.func_74778_a("name", "P2P");
        entry.func_74778_a("ip", "127.0.0.1:" + port);
        ServerData server = ServerData.func_78837_a(entry);
        // Joining from the title screen skips FML setup in GuiMultiplayer
        if (!(previous instanceof GuiMultiplayer)) {
            P2POnlineForge.ClientEvents.fml().setupServerList();
        }
        P2POnlineForge.ClientEvents.fml().connectToServer(previous, server);
        return true;
    }

    @SuppressWarnings("unchecked") // Older versions use a raw button list
    @Override
    public void addButton(RoomPanel.Control control, Runnable action) {
        ControlButton button = new ControlButton(P2P_ID + 1 + field_146292_n.size(),
                field_146294_l / 2 + control.x, field_146295_m / 2 + control.y, control, action);
        field_146292_n.add(button);
        controller.track(control, button::func_146115_a);
    }

    @Override
    public String languageCode() {
        return Minecraft.func_71410_x().field_71474_y.field_74363_ab;
    }

    @Override
    public String readClipboard() {
        return GuiScreen.func_146277_j();
    }

    @Override
    public void writeClipboard(String text) {
        GuiScreen.func_146275_d(text);
    }

    @Override
    public void back() {
        field_146297_k.func_147108_a(parent);
    }

    // FML through 1.11 requires a public class with a GuiScreen constructor
    public static final class Settings extends LegacyGui {
        public Settings(GuiScreen parent) {
            super(parent);
            super.controller.openSettings();
        }
    }

    private static final class Launcher extends GuiButton {
        Launcher(int x, int y) {
            super(P2P_ID, x, y, LauncherPlacement.WIDTH, LauncherPlacement.HEIGHT, "P2P");
        }
    }

    private static final class ControlButton extends GuiButton {
        final Runnable action;

        ControlButton(int id, int x, int y, RoomPanel.Control control, Runnable action) {
            super(id, x, y, control.width, control.height, control.text);
            field_146124_l = control.enabled;
            this.action = action;
        }
    }
}
