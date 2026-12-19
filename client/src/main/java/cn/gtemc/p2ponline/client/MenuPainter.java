package cn.gtemc.p2ponline.client;

import cn.gtemc.p2ponline.client.RoomPanel.Control;
import cn.gtemc.p2ponline.client.RoomPanel.Style;
import cn.gtemc.p2ponline.net.Room;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.BooleanSupplier;

final class MenuPainter {
    private static final int BG = 0xff111a22;
    private static final int BAR = 0xff17232c;
    private static final int RULE = 0xff2b3a46;
    private static final int INSET = 0xff1a2934;
    private static final int HOVER = 0xff243845;
    private static final int EDGE = 0xff41535f;
    private static final int WHITE = 0xffeff7fa;
    private static final int MUTED = 0xffa6bac8;
    private static final int DISABLED = 0xff8697a4;
    private static final int TIP_BG = 0xff100b1b;
    private static final int TIP_EDGE = 0xff6851a0;
    private static final int TIP_TEXT = 0xfff2edff;
    private static final int MINT = 0xff6ae2bb;
    private static final int SKY = 0xff88caff;
    private static final int RED = 0xffff9698;
    private static final int AMBER = 0xffffce80;
    private static final int[] AVATARS = {MINT, SKY, AMBER, 0xffc3a9fa, 0xffffa6b9};
    private static final int[] GEAR = {
            0b000111000, 0b010111010, 0b111111111, 0b011000110, 0b111000111,
            0b011000110, 0b111111111, 0b010111010, 0b000111000
    };
    private static final int[] CLIP = {56, 238, 130, 186, 186, 186, 130, 130, 254};
    private static final int[] COPY = {126, 66, 498, 274, 286, 272, 272, 272, 496};
    private static final int[] PEOPLE = {204, 204, 0, 480, 503, 503, 503};
    private static final int[] NODE = {16, 56, 16, 16, 254, 130, 130, 455, 130};
    private static final int[] SEARCH = {224, 272, 272, 272, 232, 12, 6, 3};
    private static final int PING_RIGHT = 1;
    private static final int PING_WIDTH = 46;
    private static final int NAME_RIGHT = PING_RIGHT - PING_WIDTH - 4;
    private final MenuCanvas canvas;
    private final int ox;
    private final int oy;
    private final int mouseX;
    private final int mouseY;
    private int protocolWidth;
    private String tooltip;

    MenuPainter(MenuCanvas canvas, int ox, int oy, int mouseX, int mouseY) {
        this.canvas = canvas;
        this.ox = ox;
        this.oy = oy;
        this.mouseX = mouseX - ox;
        this.mouseY = mouseY - oy;
    }

    private static String latency(Room.Visitor peer) {
        return peer == null || peer.latency < 0 ? "—" : peer.latency + " ms";
    }

    static String amount(long bytes) {
        if (bytes < 0) return "—";
        if (bytes < 1024) return bytes + " B";
        String units = "KMGTPE";
        int unit = 0;
        double value = bytes / 1024.0;
        while (value >= 1024 && unit < units.length() - 1) {
            value /= 1024;
            unit++;
        }
        return String.format(Locale.ROOT, value >= 100 ? "%.0f %cB" : "%.1f %cB", value, units.charAt(unit));
    }

    void paint(List<Control> controls, Map<String, BooleanSupplier> focus, String input) {
        Control edit = null;
        protocolWidth = 0;
        tooltip = null;
        for (Control item : controls) {
            if (item.style == Style.INPUT) {
                edit = item;
            }
            if (item.style == Style.NODE) {
                protocolWidth = Math.max(protocolWidth, canvas.width(item.hint));
            }
        }
        frame(edit);
        for (Control c : controls) {
            BooleanSupplier tracked = focus.get(c.id);
            boolean over = c.enabled && (mouseX >= c.x && mouseX < c.x + c.width
                    && mouseY >= c.y && mouseY < c.y + c.height || tracked != null && tracked.getAsBoolean());
            render(c, over, input);
            if (!c.label) {
                border(c.x, c.y, c.width, c.height, outline(c, over));
            }
        }
        if (tooltip != null) {
            drawTooltip();
        }
    }

    // The frame leaves a gap for the native text field, selection and caret
    private void frame(Control input) {
        rect(-149, 109, 298, 3, 0x60050a0d);
        rect(-147, 112, 294, 2, 0x30050a0d);
        border(-151, -110, 302, 220, 0xff091015);
        border(-150, -109, 300, 218, EDGE);
        rect(-149, -108, 298, 35, BAR);
        rect(-149, -73, 298, 1, RULE);
        if (input == null) {
            rect(-149, -72, 298, 139, BG);
        } else {
            rect(-149, -72, 298, input.y + 72, BG);
            rect(-149, input.y, input.x + 149, input.height, BG);
            int end = input.x + input.width;
            rect(end, input.y, 149 - end, input.height, BG);
            int below = input.y + input.height;
            rect(-149, below, 298, 67 - below, BG);
        }
        rect(-149, 67, 298, 1, RULE);
        rect(-149, 68, 298, 40, BAR);
    }

    private int outline(Control c, boolean hot) {
        if (!c.enabled) return RULE;
        switch (c.style) {
            case INPUT:
                return hot ? MINT : 0xff678397;
            case PRIMARY:
                return hot ? 0xffccffed : 0xff85eccb;
            case TAB:
                return c.on || hot ? MINT : EDGE;
            case CONFIRM:
                return hot ? WHITE : 0xffffc1ba;
            case DANGER:
                return hot ? RED : 0xff915762;
            default:
                return hot ? MINT : EDGE;
        }
    }

    private void render(Control c, boolean hot, String input) {
        int x = c.x;
        int y = c.y;
        int w = c.width;
        int h = c.height;
        int line = y + (h - 8) / 2;
        switch (c.style) {
            case TITLE:
                logo(x, y + 4);
                int titleRoom = w - 25;
                if (!c.value.isEmpty()) {
                    int statusWidth = canvas.width(c.value);
                    titleRoom -= statusWidth + 14;
                    dot(x + w - statusWidth - 10, line + 4, AMBER);
                    right(c.value, x + w, line, statusWidth, AMBER);
                }
                left(c.text, x + 25, line, titleRoom, WHITE);
                break;
            case TEXT:
                if ("prompt".equals(c.id)) {
                    left(c.text, x, line, w - 55, WHITE);
                    int length = input == null ? 0 : input.length();
                    right(length + " / " + Room.CODE_LENGTH, x + w, line, 53, length == Room.CODE_LENGTH ? MINT : MUTED);
                } else {
                    left(c.text, x, line, w, c.color);
                }
                break;
            case NOTE:
                centered(c.text, x, line, w, c.color);
                break;
            case BUSY:
                connecting(y);
                centered(c.text, x, y + 26, w, WHITE);
                break;
            case WARNING:
                warning(y, "failure".equals(c.id) ? RED : AMBER);
                centered(c.text, x, y + 33, w, c.color);
                break;
            case INPUT:
                break;
            case CODE:
                left(c.hint, x, y, w, MUTED);
                int step = Math.min(9, (w - 21) / Room.CODE_LENGTH);
                for (int i = 0; i < c.text.length() && i < Room.CODE_LENGTH; i++) {
                    centered(c.text.substring(i, i + 1), x + i * step + i / 4 * 6, y + 15, step, MINT);
                }
                break;
            case BADGE:
                dot(x, line + 4, c.color);
                left(c.text, x + 11, line, w - 11, c.color);
                break;
            case SWITCH:
            case CHOICE:
                setting(c, line, hot);
                break;
            case NAV:
                rect(x, y, w, h, hot ? HOVER : INSET);
                glyph("nodes".equals(c.id) ? NODE : PEOPLE, x + 8, line, MINT);
                if (c.stats == null) {
                    left(c.text, x + 24, line, 91, WHITE);
                    int room = w - Math.min(91, canvas.width(c.text)) - 56;
                    right(c.value, x + w - 22, line, room, MUTED);
                } else {
                    network(c, line);
                }
                chevron(x + w - 10, line, 1, hot ? MINT : MUTED);
                break;
            case COLUMNS:
                columns(c, line);
                break;
            case SEARCH:
                glyph(SEARCH, x, line, MUTED);
                left(c.text, x + 14, line, w - 14, MUTED);
                break;
            case SCROLL:
                rect(x, y, w, h, RULE);
                rect(x, y + c.thumbTop, w, c.thumbHeight, MINT);
                break;
            case PLAYER:
                player(c, line, hot);
                break;
            case ADDRESS:
                address(c, line, hot);
                break;
            case ROUTE:
                signal(x, line, c.peer != null);
                left(c.text, x + 18, line, 116, WHITE);
                right(c.hint, x + w - PING_WIDTH - 6, line, 118 - PING_WIDTH, MINT);
                right(latency(c.peer), x + w, line, PING_WIDTH, MINT);
                break;
            case TOTAL:
                transfer(c);
                break;
            case VALUE:
                rect(x, y, w, h, INSET);
                centered(c.text, x, y + 3, w, MUTED);
                centered(c.value, x, y + 14, w, c.color);
                break;
            case TAB:
                rect(x, y, w, h, c.on ? 0xff1b403d : hot ? HOVER : INSET);
                centered(c.text, x, line, w, c.on ? MINT : WHITE);
                break;
            case NODE:
                node(c, line);
                break;
            case STATUS:
                dot(x + 2, line + 4, c.color);
                left(c.text, x + 13, line, w - 14, c.color);
                break;
            default:
                button(c, hot, line);
        }
    }

    private void setting(Control c, int line, boolean hot) {
        int x = c.x;
        int y = c.y;
        int w = c.width;
        rect(x, y, w, c.height, hot ? HOVER : INSET);
        int valueRight = x + w - (c.style == Style.SWITCH ? 39 : 24);
        int valueWidth = Math.min(72, canvas.width(c.value));
        int labelWidth = valueRight - valueWidth - 6 - (x + 8);
        left(c.text, x + 8, c.hint.isEmpty() ? line : y + 5, labelWidth, c.enabled ? WHITE : DISABLED);
        if (!c.hint.isEmpty()) {
            left(c.hint, x + 8, y + 18, labelWidth, MUTED);
        }
        if (c.style == Style.SWITCH) {
            right(c.value, valueRight, line, valueWidth, !c.enabled ? DISABLED : c.on ? MINT : MUTED);
            int sx = x + w - 31;
            rect(sx, line - 2, 23, 12, !c.enabled ? RULE : c.on ? MINT : 0xff485c69);
            rect(sx + (c.on ? 13 : 2), line, 8, 8, !c.enabled ? DISABLED : c.on ? 0xff0d352d : WHITE);
        } else {
            right(c.value, valueRight, line, valueWidth, WHITE);
            chevron(x + w - 12, line, 1, hot ? MINT : MUTED);
        }
    }

    private void player(Control c, int line, boolean hot) {
        int x = c.x;
        int y = c.y;
        rect(x, y, c.width, c.height, hot ? HOVER : INSET);
        avatar(x + 8, y + (c.height - 12) / 2, c.peer);
        int nameX = x + 26;
        left(c.text, nameX, y + 3, NAME_RIGHT - nameX, WHITE);
        String ping = latency(c.peer);
        int pingLeft = PING_RIGHT - Math.min(PING_WIDTH, canvas.width(ping));
        left(c.hint, nameX, y + 12, pingLeft - nameX - 3, c.peer.direct == null ? SKY : MINT);
        right(ping, PING_RIGHT, line, PING_WIDTH, WHITE);
        right(c.upText, 60, line, 56, MINT);
        right(c.downText, 119, line, 56, SKY);
        chevron(129, line, 1, hot ? WHITE : MUTED);
    }

    private void address(Control c, int line, boolean hot) {
        int x = c.x;
        int w = c.width;
        rect(x, c.y, w, c.height, hot ? HOVER : INSET);
        int copyWidth = 14 + canvas.width(c.hint);
        int available = w - copyWidth - 18;
        String address = canvas.width(c.text) <= available ? c.text : c.value;
        boolean showAction = canvas.width(address) <= available;
        int trailing = showAction ? copyWidth : 9;
        left(address, c.text, x + 6, line, w - trailing - 16, hot ? WHITE : MUTED);
        glyph(COPY, x + w - 6 - trailing, line, MINT);
        if (showAction) {
            right(c.hint, x + w - 6, line, trailing, MINT);
        }
    }

    private void transfer(Control c) {
        int x = c.x;
        int y = c.y;
        int w = c.width;
        boolean up = "up".equals(c.id);
        int color = up ? MINT : SKY;
        rect(x, y, w, c.height, INSET);
        arrow(x + 11, y + 10, up, color);
        left(c.text, x + 24, y + 10, w - 30, MUTED);
        left(up ? c.upText : c.downText, x + 10, y + 26, w - 20, color);
        int full = w - 20;
        int gap = 6;
        int valueWidth = Math.min(full, canvas.width(c.value));
        left(c.hint, x + 10, y + 46, full - gap - valueWidth, MUTED);
        right(c.value, x + w - 10, y + 46, valueWidth, WHITE);
    }

    private void node(Control c, int line) {
        int protocol = Math.min(64, protocolWidth);
        int result = Math.min(64, canvas.width(c.value));
        int space = c.width - protocol - result - 32;
        String endpoint = c.text;
        // Clipping the middle keeps ports and path endings visible
        if (endpoint.codePointCount(0, endpoint.length()) > 10 && canvas.width(endpoint) > space) {
            String suffix = endpoint.substring(endpoint.offsetByCodePoints(endpoint.length(), -10));
            endpoint = fit(endpoint, space - canvas.width(suffix)) + suffix;
        }
        rect(c.x, c.y, c.width, c.height - 1, INSET);
        left(c.hint, c.x + 8, line, protocol, SKY);
        left(endpoint, c.text, c.x + 16 + protocol, line, space, WHITE);
        right(c.value, c.x + c.width - 8, line, result, c.color);
    }

    private void network(Control c, int line) {
        int heading = Math.max(46, Math.min(64, canvas.width(c.text) + 4));
        left(c.text, c.x + 24, line, heading - 4, WHITE);
        int x = c.x + 24 + heading;
        int space = c.width - 46 - heading;
        int[] widths = new int[c.stats.length];
        int spare = space;
        int widest = 0;
        for (int i = 0; i < c.stats.length; i++) {
            RoomPanel.NodeStat stat = c.stats[i];
            int value = Math.max(24, canvas.width(stat.value));
            widths[i] = Math.max(canvas.width(stat.label), value) + 4;
            spare -= widths[i];
            widest = Math.max(widest, widths[i]);
        }
        boolean equal = widest <= space / widths.length;
        for (int i = 0; i < c.stats.length; i++) {
            RoomPanel.NodeStat stat = c.stats[i];
            int extra = spare / (widths.length - i);
            int width = equal ? space / widths.length : widths[i] + extra;
            spare -= extra;
            rect(x, c.y + 5, 1, c.height - 10, RULE);
            centered(stat.label, x + 2, c.y + 4, width - 4, MUTED);
            centered(stat.value, x + 2, c.y + 16, width - 4, stat.available ? MINT : WHITE);
            x += width;
        }
    }

    private void columns(Control c, int line) {
        left(c.text, -131, line, NAME_RIGHT + 131, MUTED);
        right(c.hint, PING_RIGHT, line, PING_WIDTH, MUTED);
        String up = c.upText;
        String down = c.downText;
        arrow(49 - Math.min(47, canvas.width(up)), line, true, MINT);
        arrow(108 - Math.min(49, canvas.width(down)), line, false, SKY);
        right(up, 60, line, 47, MUTED);
        right(down, 119, line, 49, MUTED);
    }

    private void button(Control c, boolean hot, int line) {
        int x = c.x;
        int y = c.y;
        int w = c.width;
        int h = c.height;
        int fg = WHITE;
        int base = hot ? 0xff344c5b : 0xff263744;
        if (!c.enabled) {
            base = INSET;
            fg = DISABLED;
        } else if (c.style == Style.PRIMARY) {
            base = hot ? 0xff93f4d5 : MINT;
            fg = 0xff0b2c26;
        } else if (c.style == Style.CONFIRM) {
            base = hot ? 0xfffeb3ad : RED;
            fg = 0xff3b141b;
        } else if (c.style == Style.DANGER) {
            base = hot ? 0xff522d38 : 0xff33242f;
            fg = hot ? 0xffffc2c0 : RED;
        }
        rect(x, y, w, h, base);
        if (c.style == Style.BACK) {
            int textWidth = Math.min(canvas.width(c.text), w - 18);
            int start = x + (w - textWidth - 11) / 2;
            chevron(start + 3, line, -1, fg);
            left(c.text, start + 11, line, w - 18, fg);
            return;
        }
        int[] icon = "advanced".equals(c.id) ? GEAR :
                "pasteCode".equals(c.id) ? CLIP : "copyCode".equals(c.id) ? COPY : null;
        if (icon != null && canvas.width(c.text) + 20 <= w) {
            glyph(icon, x + (w - canvas.width(c.text) - 14) / 2, line, fg);
            centered(c.text, x + 14, line, w - 14, fg);
        } else if ("connect".equals(c.id) || "reopen".equals(c.id)) {
            centered(c.text, x + 18, line, w - 36, fg);
            chevron(x + w - 13, line, 1, fg);
        } else if (c.hasCountdown() && c.value.startsWith(c.text)) {
            String timer = c.value.substring(c.text.length());
            String text = fit(c.text, w - 6 - canvas.width(timer)) + timer;
            centered(text, c.value, x + 3, line, w - 6, fg);
        } else {
            centered(c.hasCountdown() ? c.value : c.text, x + 3, line, w - 6, fg);
        }
    }

    private void rect(int x, int y, int w, int h, int color) {
        if (w > 0 && h > 0) {
            canvas.fill(ox + x, oy + y, ox + x + w, oy + y + h, color);
        }
    }

    private void border(int x, int y, int w, int h, int color) {
        rect(x, y, w, 1, color);
        rect(x, y + h - 1, w, 1, color);
        rect(x, y + 1, 1, h - 2, color);
        rect(x + w - 1, y + 1, 1, h - 2, color);
    }

    private void left(String text, int x, int y, int width, int color) {
        left(text, text, x, y, width, color);
    }

    private void left(String text, String full, int x, int y, int width, int color) {
        String visible = caption(text, full, x, y, width);
        if (!visible.isEmpty()) {
            canvas.text(visible, ox + x, oy + y, color);
        }
    }

    private void right(String text, int x, int y, int width, int color) {
        String visible = caption(text, text, x - width, y, width);
        if (!visible.isEmpty()) {
            canvas.text(visible, ox + x - canvas.width(visible), oy + y, color);
        }
    }

    private void centered(String text, int x, int y, int width, int color) {
        centered(text, text, x, y, width, color);
    }

    private void centered(String text, String full, int x, int y, int width, int color) {
        String visible = caption(text, full, x, y, width);
        if (!visible.isEmpty()) {
            canvas.text(visible, ox + x + (width - canvas.width(visible)) / 2, oy + y, color);
        }
    }

    private String caption(String text, String full, int x, int y, int width) {
        String visible = fit(text, width);
        // Only pointer hover reveals clipped text, including on read-only rows
        if (mouseX >= x && mouseX < x + width && mouseY >= y - 1 && mouseY < y + 9
                && !visible.equals(full)) {
            tooltip = full;
        }
        return visible;
    }

    private String fit(String text, int width) {
        if (canvas.width(text) <= width) return text;
        int room = width - canvas.width("…");
        if (room <= 0) return "";
        return text.substring(0, prefixEnd(text, room)) + "…";
    }

    private int prefixEnd(String text, int width) {
        int low = 0;
        int high = text.codePointCount(0, text.length());
        while (low < high) {
            int mid = (low + high + 1) >>> 1;
            int end = text.offsetByCodePoints(0, mid);
            if (canvas.width(text.substring(0, end)) <= width) {
                low = mid;
            } else {
                high = mid - 1;
            }
        }
        return text.offsetByCodePoints(0, low);
    }

    private void drawTooltip() {
        int limit = Math.min(320, 2 * ox - 20);
        List<String> lines = new ArrayList<>();
        String rest = tooltip;
        int width = 0;
        while (!rest.isEmpty()) {
            int end = prefixEnd(rest, limit);
            if (end == 0) return;
            if (end < rest.length()) {
                int space = rest.lastIndexOf(' ', end - 1);
                if (space > end / 2) {
                    end = space + 1;
                }
            }
            String line = rest.substring(0, end);
            lines.add(line);
            width = Math.max(width, canvas.width(line));
            rest = rest.substring(end);
        }
        width += 12;
        int x = mouseX + 10;
        if (x + width > ox - 4) {
            x = Math.max(-ox + 4, mouseX - 10 - width);
        }
        // Long URLs split above and below the pointer when neither side has enough room
        int above = Math.max(0, (oy + mouseY - 20) / 10);
        int below = Math.max(0, (oy - mouseY - 20) / 10);
        int top = lines.size() <= above ? lines.size() : lines.size() <= below ? 0 : above;
        if (top > 0) {
            tooltipBox(lines.subList(0, top), x, mouseY - 16 - 10 * top, width);
        }
        if (top < lines.size() && below > 0) {
            tooltipBox(lines.subList(top, Math.min(lines.size(), top + below)), x, mouseY + 8, width);
        }
    }

    private void tooltipBox(List<String> lines, int x, int y, int width) {
        int height = lines.size() * 10 + 8;
        rect(x, y, width, height, TIP_BG);
        border(x + 1, y + 1, width - 2, height - 2, TIP_EDGE);
        int row = oy + y + 5;
        for (String line : lines) {
            canvas.text(line, ox + x + 6, row, TIP_TEXT);
            row += 10;
        }
    }

    private void glyph(int[] rows, int x, int y, int color) {
        // Taller icons are centred on the seven-pixel lettering
        y += (7 - rows.length) / 2;
        for (int row = 0; row < rows.length; row++) {
            int start = -1;
            for (int col = 0; col <= 9; col++) {
                if ((rows[row] & (256 >> col)) != 0) {
                    if (start < 0) {
                        start = col;
                    }
                } else if (start >= 0) {
                    rect(x + start, y + row, col - start, 1, color);
                    start = -1;
                }
            }
        }
    }

    private void connecting(int y) {
        border(-41, y, 12, 12, SKY);
        border(29, y, 12, 12, MINT);
        rect(-37, y + 4, 4, 4, SKY);
        rect(33, y + 4, 4, 4, MINT);
        int step = (int) Math.floorMod(System.nanoTime() / 165_000_000L, 7L);
        for (int i = 0; i < 7; i++) {
            int distance = Math.abs(step - i);
            rect(-23 + i * 7, y + 4, 4, 4, distance == 0 ? MINT : distance == 1 ? SKY : EDGE);
        }
    }

    private void warning(int y, int color) {
        for (int i = -10; i <= 10; i++) {
            int radius = 10 - Math.abs(i);
            if (radius < 2) {
                rect(-radius, y + i + 10, 2 * radius + 1, 1, color);
            } else {
                rect(-radius, y + i + 10, 2, 1, color);
                rect(radius - 1, y + i + 10, 2, 1, color);
            }
        }
        rect(0, y + 6, 1, 6, color);
        rect(0, y + 13, 1, 2, color);
    }

    private void logo(int x, int y) {
        rect(x + 3, y + 3, 11, 10, 0xff42657a);
        rect(x + 5, y + 5, 7, 6, BAR);
        rect(x, y + 8, 8, 8, MINT);
        rect(x + 2, y + 10, 4, 4, BAR);
        rect(x + 9, y, 8, 8, SKY);
        rect(x + 11, y + 2, 4, 4, BAR);
    }

    private void avatar(int x, int y, Room.Visitor peer) {
        if (peer.name != null && !peer.name.isEmpty() && canvas.playerHead(peer.name, ox + x, oy + y, 12)) return;
        int color = AVATARS[(int) Math.floorMod(peer.id, (long) AVATARS.length)];
        rect(x, y, 12, 12, color);
        rect(x, y, 12, 3, 0x5504192c);
        rect(x + 2, y + 5, 2, 2, BG);
        rect(x + 8, y + 5, 2, 2, BG);
        rect(x + 4, y + 9, 4, 1, BG);
    }

    private void signal(int x, int y, boolean online) {
        for (int i = 0; i < 4; i++) {
            rect(x + i * 3, y + 6 - 2 * i, 2, 2 + i * 2, online ? MINT : MUTED);
        }
    }

    private void dot(int x, int y, int color) {
        rect(x + 1, y - 3, 4, 6, color);
        rect(x, y - 2, 6, 4, color);
    }

    private void chevron(int x, int line, int direction, int color) {
        for (int i = -3; i <= 3; i++) {
            rect(x + (1 - Math.abs(i)) * direction, line + 3 + i, 2, 1, color);
        }
    }

    private void arrow(int x, int y, boolean up, int color) {
        rect(x + 3, y, 1, 8, color);
        for (int i = 0; i < 4; i++) {
            int top = y + (up ? i : 7 - i);
            rect(x + 3 - i, top, 1, 1, color);
            rect(x + 3 + i, top, 1, 1, color);
        }
    }
}
