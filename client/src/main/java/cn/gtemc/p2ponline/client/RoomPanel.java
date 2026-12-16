package cn.gtemc.p2ponline.client;

import cn.gtemc.p2ponline.net.NodeDirectory;
import cn.gtemc.p2ponline.net.NodeDirectory.Category;
import cn.gtemc.p2ponline.net.NodeDirectory.Phase;
import cn.gtemc.p2ponline.net.NodeDirectory.Status;
import cn.gtemc.p2ponline.net.Room;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.concurrent.TimeUnit;

public final class RoomPanel {
    private static final int WHITE = 0xfff0f6fb;
    private static final int GRAY = 0xffacbdca;
    private static final int GREEN = 0xff67e8bd;
    private static final int GOLD = 0xffffcc7c;
    private static final int ERROR = 0xffff9297;
    private static final int SKY = 0xff88caff;
    private static final int VISIBLE_GUESTS = 4;
    private final Session session;
    private final Bridge bridge;
    private final int[] firstNode = new int[Category.values().length];
    private final Translations language;
    private String draft = "";
    private String message = "";
    private String messageState = "";
    private long until;
    private Page page = Page.ROOM;
    private boolean settingsRoot;
    private boolean confirming;
    private boolean problem;
    private boolean kicking;
    private int firstGuest;
    private Category nodeCategory = Category.SIGNAL;
    private String search = "";
    private double wheel;
    private long selected;

    public static String screenTitle(String languageCode) {
        return Translations.forLanguage(languageCode).text("title");
    }

    public RoomPanel(Bridge bridge) {
        this(bridge, WorldRooms.SESSION);
    }

    RoomPanel(Bridge bridge, Session session) {
        this.bridge = bridge;
        this.session = session;
        if (session.joining != null) {
            session.joining = this;
        }
        language = Translations.forLanguage(bridge.languageCode());
    }

    private static String directIp(Room.Visitor visitor) {
        return visitor == null || visitor.direct == null || visitor.direct.isUnresolved()
                ? "" : visitor.direct.getAddress().getHostAddress();
    }

    private static String nodeNotice(Phase phase) {
        switch (phase) {
            case LOADING:
                return "nodes.loading";
            case UPDATING:
                return "nodes.updating";
            case UPDATED:
                return "nodes.updated";
            case UPDATE_FAILED:
                return "nodes.offline";
            case PARTIAL_UPDATE:
                return "nodes.partial";
            case RESETTING:
                return "nodes.resetting";
            case RESET:
                return "nodes.restored";
            case RESET_FAILED:
                return "nodes.resetFailed";
            case CACHE_FAILED:
                return "nodes.failed";
            default:
                return null;
        }
    }

    private static boolean finished(String s) {
        return "FAILED".equals(s) || "CLOSED".equals(s) || "TIMEOUT".equals(s) || "UNREACHABLE".equals(s);
    }

    private String t(String key, Object... args) {
        return language.text(key, args);
    }

    String inputLabel() {
        return t(searching() ? "guests.search" : "code");
    }

    void openSettings() {
        settingsRoot = true;
        page = Page.ADVANCED;
    }

    boolean deciding() {
        return session.prompt != null && session.joining == this;
    }

    public List<Control> buttons() {
        Layout ui = new Layout();
        String state = session.state();
        if (deciding()) {
            int seconds = session.secondsLeft();
            Control decline;
            if (session.prompt == JoinPrompt.CONFIRM_DISCONNECT) {
                decline = confirm(ui, t("confirm.disconnect"), null, "cancelDecline", "confirmDecline", t("join.decline"));
            } else {
                ui.title("title", t("title"));
                ui.note(-32, t("join.ready"), GREEN);
                ui.add("enterWorld", t("join.enter"), -132, 3, 128, 24, Style.PRIMARY, seconds > 0);
                decline = ui.add("declineJoin", t("join.decline"), 4, 3, 128, 24, Style.DANGER, true);
            }
            decline.value = t("join.countdown", decline.text, seconds);
            return ui.controls;
        }
        if (page == Page.GUESTS && (!session.hosting || !"HOSTING".equals(state))) {
            page = Page.ROOM;
            selected = 0;
            kicking = false;
        }
        if (page == Page.NODES) {
            networkSettings(ui);
        } else if (page == Page.RESET_NODES) {
            confirmNodeReset(ui);
        } else if (page == Page.ADVANCED) {
            advancedSettings(ui, state);
        } else if (page == Page.GUESTS) {
            manageGuests(ui);
        } else if (("IDLE".equals(state) || finished(state)) && bridge.needsLan()) {
            ui.title("lan", t("reopen"));
            ui.top("advanced", t("advanced"));
            ui.note(-29, t("lan.guide"), WHITE);
            ui.main(1, "openLan", t("lan.open"));
            ui.back("back", t("back"));
        } else if (finished(state)) {
            ui.title("title", t("title"));
            ui.top("advanced", t("advanced"));
            ui.label("failure", failure(state), -136, -49, 272, 42, Style.WARNING, ERROR);
            ui.main(16, "retry", session.hosting ? t("retry.host") : t("retry.join"));
            ui.back("back", t("back"));
        } else if ("IDLE".equals(state)) {
            home(ui, state);
        } else if (confirming) {
            if (session.hosting) {
                confirm(ui, t("confirm.host"), t("stop.host"), "cancel", "confirmStop", t("close"));
            } else if ("CONNECTED".equals(state)) {
                confirm(ui, t("confirm.guest"), null, "cancel", "confirmStop", t("leave"));
            } else {
                confirm(ui, t("confirm.join"), null, "cancel", "confirmStop", t("stop.join"));
            }
        } else if ("STARTING".equals(state) || "JOINING".equals(state) || "READY".equals(state)) {
            ui.title("title", t("title"));
            boolean reply = !session.hosting && !"READY".equals(state) && session.settings.backup() && !session.settings.relayOnly();
            int top = reply ? -52 : -32;
            ui.label("progress", session.hosting ? t("opening") : t("joining"), -136, top, 272, 36, Style.BUSY, WHITE);
            hint(ui, top + 42, state, reply ? t("reply.hint") : t("checking"));
            if (reply) {
                ui.action("copyReply", t("copy.reply"), -84, 24, 168, !session.code().isEmpty());
            }
            ui.back("back", t("back"));
            ui.end("stop", t("cancel.join"));
        } else if (session.hosting) {
            hosting(ui, state);
        } else {
            guest(ui);
        }
        return ui.controls;
    }

    private void home(Layout ui, String state) {
        ui.title("title", t("title"));
        ui.top("advanced", t("advanced"));
        if (WorldRooms.open()) {
            ui.note(-31, t("published"), GREEN);
            ui.main(1, "reopen", t("reopen"));
        } else if (WorldRooms.discoveryFailed()) {
            ui.note(-31, t("error"), ERROR);
        } else if (WorldRooms.discovering()) {
            ui.label("progress", t("discovering"), -136, -21, 272, 36, Style.BUSY, WHITE);
        } else {
            ui.label("prompt", t("input", Room.CODE_LENGTH), -132, -53, 264, 14, Style.TEXT, WHITE);
            ui.add("roomCode", draft, -132, -32, 198, 20, Style.INPUT, true);
            ui.action("pasteCode", t("paste"), 72, -32, 60, true);
            ui.main(0, "connect", t("join"));
            hint(ui, 31, state, session.settings.relayOnly() ? t("relay.active") : t("invite.hint"));
            if (session.settings.backup()) {
                ui.add("backup", t("paste.invite"), 4, 76, 128, 22, Style.LINK, true);
            }
        }
        ui.back("back", t("back"));
    }

    private void hosting(Layout ui, String state) {
        ui.title("hosting", session.paused() ? t("guests.paused") : t("hosting"));
        ui.top("advanced", t("advanced"));
        boolean backup = session.settings.backup();
        int codeY = backup ? -61 : -47;
        ui.label("code", session.code(), -132, codeY, 168, 28, Style.CODE, GREEN).values(t("code"), "");
        ui.add("copyCode", t("copy.code"), 44, codeY + 1, 88, 26, Style.PRIMARY, true);
        if (activeMessage(state) || session.settings.relayOnly()) {
            hint(ui, backup ? -29 : -18, state, t("relay.active"));
        }
        ui.add("manage", t("guests.manage"), -132, backup ? -5 : 7, 264, backup ? 32 : 36, Style.NAV, true)
                .values("", session.paths(language));
        if (backup) {
            ui.action("copyInvite", t("copy.invite"), -132, 37, 128, true);
            ui.action("pasteReply", t("paste.reply"), 4, 37, 128, !session.paused() && !session.settings.relayOnly());
        }
        ui.back("back", t("back.game"));
        ui.end("stop", t("close"));
    }

    private void guest(Layout ui) {
        ui.title("guest", t("my.connection"));
        ui.top("advanced", t("advanced"));
        statistics(ui, session.connection(), false);
        ui.back("back", t("back"));
        ui.end("stop", t("leave"));
    }

    private void advancedSettings(Layout ui, String state) {
        ClientSettings settings = session.settings;
        ui.title("advanced.title", t("advanced.title"));
        ui.top("closeAdvanced", t("back"));
        toggle(ui, -68, "toggleAuto", "auto", settings.autoHost());
        toggle(ui, -35, "toggleBackup", "backup", settings.backup());
        toggle(ui, -2, "toggleRelay", "relay", settings.relayOnly());
        String level = settings.level().name().toLowerCase(Locale.ROOT);
        ui.add("cycleLog", t("advanced.log"), -139, 31, 278, 31, Style.CHOICE, true)
                .values(t("log.hint." + level), t("log." + level));
        if (activeMessage(state) && problem) {
            ui.note(76, message, ERROR);
        } else {
            Control nodes = ui.add("nodes", t("nodes.link"), -139, 72, 278, 28, Style.NAV, true);
            if ("IDLE".equals(state) || finished(state)) {
                nodes.value = t("nodes.short");
            } else {
                nodes.stats = session.network(language);
            }
        }
    }

    private void toggle(Layout ui, int y, String id, String key, boolean on) {
        ui.add(id, t("advanced." + key), -139, y, 278, 31, Style.SWITCH, true)
                .values(t("advanced." + key + ".hint"), t(on ? "on" : "off")).on = on;
    }

    private String name(Room.Visitor visitor) {
        return visitor.name == null ? t("guests.unknown", visitor.port) : visitor.name;
    }

    private void manageGuests(Layout ui) {
        List<Room.Visitor> guests = session.visitors();
        if (selected != 0) {
            for (Room.Visitor visitor : guests) {
                if (visitor.id == selected) {
                    guestDetails(ui, visitor);
                    return;
                }
            }
            selected = 0;
            kicking = false;
        }

        List<Room.Visitor> visible = filtered(guests);
        int count = visible.size();
        firstGuest = Math.min(firstGuest, Math.max(0, count - VISIBLE_GUESTS));
        ui.title("guests.title", search.trim().isEmpty() ? t("guests.title", guests.size()) :
                t("guests.filtered", count, guests.size()));
        ui.top("closeGuests", t("back"));
        ui.label("search", t("guests.search"), -132, -65, 51, 20, Style.SEARCH, GRAY);
        ui.add("guestSearch", search, -78, -65, 210, 20, Style.INPUT, true);
        if (count == 0) {
            boolean empty = guests.isEmpty();
            ui.note(1, t(empty ? "guests.empty" : "guests.noMatches"), WHITE);
        } else {
            Control headings = ui.label("columns", t("guests.player"), -132, -42, 264, 14, Style.COLUMNS, GRAY);
            headings.hint = t("stats.latency");
            headings.upText = t("stats.up.short");
            headings.downText = t("stats.down.short");
            int top = -27;
            int rowHeight = 23;
            for (int i = firstGuest; i < Math.min(firstGuest + VISIBLE_GUESTS, count); i++) {
                Room.Visitor visitor = visible.get(i);
                ui.add("guest-" + visitor.id, name(visitor), -139, top + (i - firstGuest) * rowHeight,
                                276, rowHeight - 1, Style.PLAYER, true)
                        .values(t(visitor.direct == null ? "stats.relay" : "stats.direct"), "").peer(visitor);
            }
            ui.scroll(t("guests.player"), top, rowHeight, VISIBLE_GUESTS, count, firstGuest);
        }
        boolean paused = session.paused();
        ui.label("accept", t(paused ? "guests.blocked" : "guests.allow"),
                -132, 76, 135, 20, Style.BADGE, paused ? GOLD : GREEN);
        ui.action("pause", t(paused ? "guests.resume" : "guests.pause"), 20, 76, 112, true);
    }

    private void guestDetails(Layout ui, Room.Visitor visitor) {
        if (kicking) {
            confirm(ui, t("guests.confirm", name(visitor)), t("guests.warning"), "cancelKick",
                    "kick-" + visitor.id, t("disconnect.player"));
            return;
        }

        ui.title("visitor", name(visitor));
        ui.top("closeDetail", t("back"));
        statistics(ui, visitor, true);
        boolean feedback = visitor.direct != null && activeMessage(session.state());
        String label = feedback ? message : t("guests.bridge", visitor.port);
        int color = feedback ? (problem ? ERROR : GREEN) : GRAY;
        ui.label("bridge", label, -132, 76, 149, 20, Style.TEXT, color);
        ui.end("disconnectGuest", t("disconnect.player"));
    }

    private List<Room.Visitor> filtered(List<Room.Visitor> guests) {
        String query = search.trim().toLowerCase(Locale.ROOT);
        if (query.isEmpty()) return guests;
        List<Room.Visitor> result = new ArrayList<>();
        for (Room.Visitor visitor : guests) {
            if (name(visitor).toLowerCase(Locale.ROOT).contains(query)
                    || directIp(visitor).toLowerCase(Locale.ROOT).contains(query)) {
                result.add(visitor);
            }
        }
        return result;
    }

    private boolean searching() {
        return page == Page.GUESTS && selected == 0;
    }

    boolean updateSearch(String text) {
        if (!searching() || text == null || text.equals(search)) return false;
        search = text;
        firstGuest = 0;
        wheel = 0;
        return true;
    }

    private int scrollLimit() {
        if (page == Page.NODES) {
            Status status = session.nodeStatus(nodeCategory);
            return status.entries.size() - visibleNodes(status.phase);
        } else if (searching() && session.hosting && "HOSTING".equals(session.state())) {
            return filtered(session.visitors()).size() - VISIBLE_GUESTS;
        }
        return 0;
    }

    boolean scrollTo(double fraction) {
        int max = scrollLimit();
        if (max <= 0 || !Double.isFinite(fraction)) return false;
        wheel = 0;
        int first = (int) Math.round(max * Math.max(0, Math.min(1, fraction)));
        if (page == Page.NODES) {
            firstNode[nodeCategory.ordinal()] = first;
        } else {
            firstGuest = first;
        }
        return true;
    }

    boolean scroll(double amount) {
        if (amount == 0 || !Double.isFinite(amount)) return false;
        int max = scrollLimit();
        if (max <= 0) return false;
        // Accumulate fractional trackpad input until a whole row can scroll
        if (wheel * amount < 0) {
            wheel = 0;
        }
        wheel += Math.max(-max, Math.min(max, amount));
        int steps = (int) wheel;
        wheel -= steps;
        if (page == Page.NODES) {
            int index = nodeCategory.ordinal();
            firstNode[index] = Math.min(max, Math.max(0, firstNode[index] - steps));
        } else {
            firstGuest = Math.min(max, Math.max(0, firstGuest - steps));
        }
        return true;
    }

    private void statistics(Layout ui, Room.Visitor visitor, boolean host) {
        String route = visitor == null ? t("stats.pending") : t(visitor.direct == null ? "stats.relay" : "stats.direct");
        String ip = host ? directIp(visitor) : "";
        ui.label("route", route, -132, -63, 264, 22, Style.ROUTE, WHITE)
                .values(t("stats.latency"), "").peer(visitor);
        if (!ip.isEmpty()) {
            ui.add("copyIp", t("guests.direct", ip), -138, -41, 276, 21, Style.ADDRESS, true)
                    .values(t("ip.copy"), ip);
        }
        ui.label("up", t("stats.up"), -132, -10, 128, 65, Style.TOTAL, WHITE)
                .values(t("stats.totalUp"), "").peer(visitor);
        ui.label("down", t("stats.down"), 4, -10, 128, 65, Style.TOTAL, WHITE)
                .values(t("stats.totalDown"), "").peer(visitor);
    }

    private Control confirm(Layout ui, String title, String hint, String cancel, String confirm, String action) {
        ui.title("confirm", t("confirm.title"));
        ui.label("warning", title, -136, hint == null ? -24 : -39, 272, 42, Style.WARNING, WHITE);
        if (hint != null) {
            ui.note(12, hint, GRAY);
        }
        ui.action(cancel, t("cancel"), -132, 77, 128, true);
        return ui.add(confirm, action, 4, 77, 128, 20, Style.CONFIRM, true);
    }

    private void networkSettings(Layout ui) {
        Status status = session.nodeStatus(nodeCategory);
        Control title = ui.title("nodes.title", t("nodes.title"));
        if (status.background) {
            title.value = t("nodes.background");
        }
        ui.top("closeNodes", t("back"));
        ui.add("nodeSignal", t("nodes.signal"), -139, -67, 90, 19, Style.TAB, true).on = nodeCategory == Category.SIGNAL;
        ui.add("nodeStun", "STUN", -45, -67, 90, 19, Style.TAB, true).on = nodeCategory == Category.STUN;
        ui.add("nodeRelay", t("stats.relay"), 49, -67, 90, 19, Style.TAB, true).on = nodeCategory == Category.RELAY;
        nodeMetrics(ui, status);
        if (nodeCategory == Category.SIGNAL) {
            boolean on = NodeDirectory.allowPlaintext();
            ui.add("plaintext", t("nodes.plaintext"), -139, -17, 278, 17, Style.SWITCH, !status.busy())
                    .values("", t(on ? "on" : "off")).on = on;
        }
        nodeList(ui, status);
        nodeActions(ui, status);
    }

    private void nodeActions(Layout ui, Status status) {
        boolean relay = nodeCategory == Category.RELAY;
        boolean ready = !status.busy() && status.candidates > 0;
        if (status.phase == Phase.TESTING) {
            ui.add("cancelTest", t("nodes.stopTest"), -132, 76, relay ? 84 : 128, 20, Style.DANGER, true);
        } else {
            ui.add("retest", t(relay ? "nodes.test" : "nodes.quick"), -132, 76, relay ? 84 : 68, 20, Style.PRIMARY, ready);
            if (!relay) {
                ui.action("testAll", t("nodes.all"), -60, 76, 56, ready);
            }
        }
        boolean updating = status.phase == Phase.UPDATING;
        ui.add(updating ? "cancelUpdate" : "refresh", t(updating ? "nodes.stopUpdate" : "nodes.update"),
                relay ? -42 : 0, 76, relay ? 84 : 72, 20, updating ? Style.DANGER : Style.ACTION, updating || !status.busy());
        ui.add("resetNodes", t("nodes.reset"), relay ? 48 : 76, 76, relay ? 84 : 56, 20, Style.DANGER, !status.busy());
    }

    private void confirmNodeReset(Layout ui) {
        String name = nodeCategory == Category.SIGNAL ? t("nodes.signal") :
                nodeCategory == Category.RELAY ? t("stats.relay") : "STUN";
        confirm(ui, t("nodes.resetTitle", name), t("nodes.resetHint"), "cancelReset", "confirmReset",
                t("nodes.restore"));
        if (nodeCategory == Category.SIGNAL) {
            ui.note(31, t("nodes.resetPlaintext"), GRAY);
        }
    }

    private void nodeMetrics(Layout ui, Status status) {
        boolean loading = status.phase == Phase.LOADING;
        boolean testing = status.phase == Phase.TESTING || status.background;
        boolean cancelled = status.phase == Phase.CANCELLED;
        ui.preferred = status.cached == 0 && status.recommended > 0;
        boolean measured = status.total > 0 ? status.finished > 0 : status.cached > 0;
        String label = cancelled ? "nodes.cancelled" : testing ? "nodes.testing" :
                                                       status.total > 0 ? "nodes.tested" : "nodes.cached";
        String progress = status.total > 0 ? status.finished + "/" + status.total :
                loading || testing || cancelled ? "—" : Integer.toString(status.cached);
        ui.metric(0, t("nodes.candidates"), loading ? "—" : Integer.toString(status.candidates), WHITE);
        if (ui.preferred) {
            ui.metric(1, t("nodes.recommended"), Integer.toString(status.recommended), SKY);
        }
        ui.metric(2, t(label), progress, testing || cancelled ? GOLD : WHITE);
        ui.metric(3, t("nodes.available"), measured ? Integer.toString(status.successful) : "—",
                !measured ? GRAY : status.successful > 0 ? GREEN : ERROR);
        ui.metric(4, t("nodes.fastest"), status.fastest > 0 ? status.fastest + " ms" : "—",
                status.fastest > 0 ? GREEN : GRAY);
    }

    private int visibleNodes(Phase phase) {
        int rows = nodeCategory == Category.SIGNAL ? 4 : 5;
        return nodeNotice(phase) == null ? rows : rows - 1;
    }

    private void nodeList(Layout ui, Status status) {
        int count = status.entries.size();
        int rows = visibleNodes(status.phase);
        int rowHeight = 15;
        int top = 63 - rowHeight * rows;
        String notice = nodeNotice(status.phase);
        if (notice != null) {
            int color;
            switch (status.phase) {
                case UPDATED:
                case RESET:
                    color = GREEN;
                    break;
                case UPDATE_FAILED:
                case RESET_FAILED:
                case CACHE_FAILED:
                    color = ERROR;
                    break;
                default:
                    color = GOLD;
            }
            ui.label("status", t(notice), -132, top - rowHeight, 264, rowHeight, Style.STATUS, color);
        }
        if (count == 0) {
            if (notice == null) {
                ui.note(top + (rows * rowHeight - 19) / 2, t("nodes.empty"), GRAY);
            }
            return;
        }
        int index = nodeCategory.ordinal();
        int first = Math.min(firstNode[index], Math.max(0, count - rows));
        firstNode[index] = first;
        for (int i = first; i < Math.min(count, first + rows); i++) {
            NodeDirectory.Entry entry = status.entries.get(i);
            String result;
            int color;
            if (entry.millis > 0) {
                result = entry.millis + " ms";
                color = GREEN;
            } else if (entry.millis < 0) {
                result = t("nodes.unreachable");
                color = ERROR;
            } else if (ui.preferred && entry.recommended) {
                result = t("nodes.recommended");
                color = SKY;
            } else {
                result = t("nodes.untested");
                color = GRAY;
            }
            ui.label("node-" + i, entry.endpoint, -139, top + (i - first) * rowHeight,
                    count > rows ? 276 : 278, rowHeight, Style.NODE, color).values(entry.protocol, result);
        }
        ui.scroll(t("nodes.title"), top, rowHeight, rows, count, first);
    }

    private void showNodes(Category category) {
        page = Page.NODES;
        nodeCategory = category;
        wheel = 0;
    }

    String backAction() {
        if (deciding()) return session.prompt == JoinPrompt.CONFIRM_DISCONNECT ? "cancelDecline" : "declineJoin";
        if (page == Page.RESET_NODES) return "cancelReset";
        if (page == Page.NODES) return "closeNodes";
        if (page == Page.ADVANCED) return "closeAdvanced";
        if (page == Page.GUESTS) return kicking ? "cancelKick" : selected != 0 ? "closeDetail" : "closeGuests";
        return confirming && !finished(session.state()) ? "cancel" : "back";
    }

    void rememberInput(String value) {
        if (page == Page.ROOM && "IDLE".equals(session.state()) && value != null) {
            draft = value;
        } else {
            updateSearch(value);
        }
    }

    public void press(String id, String input) {
        for (Control c : buttons()) {
            if (!c.enabled || c.label || c.maxLength != 0 || !c.id.equals(id)) continue;
            message = "";
            rememberInput(input);
            if (deciding()) {
                pressJoinPrompt(id);
            } else {
                switch (page) {
                    case ADVANCED:
                        pressSetting(id);
                        break;
                    case NODES:
                    case RESET_NODES:
                        pressNode(c);
                        break;
                    case GUESTS:
                        pressGuest(c);
                        break;
                    case ROOM:
                        pressRoom(id);
                        break;
                }
            }
            return;
        }
    }

    private void pressJoinPrompt(String id) {
        switch (id) {
            case "enterWorld":
                if (session.secondsLeft() > 0 && "READY".equals(session.state()) && bridge.isCurrentMenu()) {
                    session.startLogin(this);
                } else {
                    session.decline(this);
                }
                break;
            case "declineJoin":
                session.confirmDisconnect(this);
                break;
            case "cancelDecline":
                session.prompt = JoinPrompt.RETURNED;
                break;
            case "confirmDecline":
                session.decline(this);
                break;
        }
    }

    private void pressSetting(String id) {
        boolean saved;
        switch (id) {
            case "toggleAuto":
                saved = session.settings.setAutoHost(!session.settings.autoHost());
                break;
            case "toggleBackup":
                saved = session.settings.setBackup(!session.settings.backup());
                break;
            case "toggleRelay":
                saved = session.toggleRelay();
                break;
            case "cycleLog":
                saved = session.cycleLog();
                break;
            case "nodes":
                showNodes(Category.SIGNAL);
                return;
            case "closeAdvanced":
                if (settingsRoot) {
                    bridge.back();
                } else {
                    page = Page.ROOM;
                }
                return;
            default:
                return;
        }
        if (!saved) {
            note(t("settings.failed"), true);
        }
    }

    private void pressNode(Control control) {
        switch (control.id) {
            case "nodeSignal":
                showNodes(Category.SIGNAL);
                break;
            case "nodeStun":
                showNodes(Category.STUN);
                break;
            case "nodeRelay":
                showNodes(Category.RELAY);
                break;
            case "plaintext":
                NodeDirectory.allowPlaintext(!control.on);
                break;
            case "retest":
                session.testNodes(nodeCategory, nodeCategory != Category.RELAY);
                break;
            case "testAll":
                session.testNodes(nodeCategory, false);
                break;
            case "refresh":
                session.updateNodes(nodeCategory);
                break;
            case "cancelUpdate":
            case "cancelTest":
                session.cancelNodes(nodeCategory);
                break;
            case "resetNodes":
                page = Page.RESET_NODES;
                break;
            case "cancelReset":
                page = Page.NODES;
                break;
            case "confirmReset":
                session.resetNodes(nodeCategory);
                firstNode[nodeCategory.ordinal()] = 0;
                showNodes(nodeCategory);
                break;
            case "closeNodes":
                page = Page.ADVANCED;
                break;
        }
    }

    private void pressGuest(Control control) {
        String id = control.id;
        switch (id) {
            case "closeGuests":
                page = Page.ROOM;
                break;
            case "pause":
                session.pause(!session.paused());
                break;
            case "closeDetail":
                selected = 0;
                break;
            case "copyIp":
                copy(control.value, t("ip.copied"));
                break;
            case "disconnectGuest":
                kicking = true;
                break;
            case "cancelKick":
                kicking = false;
                break;
            default:
                // buttons() includes the current guest ID, so stale clicks can't affect a new guest
                if (id.startsWith("guest-")) {
                    selected = Long.parseLong(id.substring(6));
                } else if (id.startsWith("kick-")) {
                    session.disconnect(selected);
                    kicking = false;
                    selected = 0;
                }
        }
    }

    private void pressRoom(String id) {
        switch (id) {
            case "openLan":
                bridge.openLan();
                break;
            case "advanced":
                page = Page.ADVANCED;
                break;
            case "manage":
                page = Page.GUESTS;
                firstGuest = 0;
                search = "";
                wheel = 0;
                selected = 0;
                break;
            case "connect":
                join(draft.trim().toLowerCase(Locale.ROOT), false);
                break;
            case "pasteCode":
                pasteCode();
                break;
            case "backup":
                String link = paste();
                if (link != null) {
                    join(link, true);
                }
                break;
            case "copyCode":
                copy(session.code(), t("copied"));
                break;
            case "copyInvite":
                copy(session.invitation(), t("copied.invite"));
                break;
            case "pasteReply":
                pasteReply();
                break;
            case "copyReply":
                copy(session.code(), t("reply.copied"));
                break;
            case "stop":
                confirming = true;
                break;
            case "cancel":
                confirming = false;
                break;
            case "confirmStop":
                session.close();
                confirming = false;
                draft = "";
                break;
            case "retry":
            case "reopen":
                boolean host = session.hosting || "reopen".equals(id);
                session.close();
                if (host) {
                    WorldRooms.reopen();
                }
                confirming = false;
                break;
            case "back":
                if (session.joining == this) {
                    session.leftJoinScreen = true;
                }
                if (finished(session.state())) {
                    session.close();
                }
                bridge.back();
                break;
        }
    }

    private void pasteCode() {
        String value = paste();
        if (value == null) return;
        if (!value.matches("[0-9a-zA-Z]{" + Room.CODE_LENGTH + "}")) {
            note(t("invalid.code"), true);
        } else {
            draft = value.toLowerCase(Locale.ROOT);
            note(t("pasted"), false);
        }
    }

    private void pasteReply() {
        String reply = paste();
        if (reply != null) {
            boolean ok = reply.length() <= 512 && session.reply(reply);
            note(ok ? t("reply.ok") : t("reply.invalid"), !ok);
        }
    }

    private void join(String value, boolean backup) {
        try {
            if (backup ? !value.startsWith("P1-") : !value.matches("[a-z0-9]{" + Room.CODE_LENGTH + "}")) {
                throw new IllegalArgumentException();
            }
            session.open(0, value);
            session.leftJoinScreen = false;
            session.prompt = null;
            session.joining = this;
            draft = backup ? "" : value;
        } catch (IllegalArgumentException e) {
            note(backup ? t("invite.invalid") : t("code.incomplete", Room.CODE_LENGTH), true);
        } catch (RuntimeException e) {
            note(t("failed"), true);
        }
    }

    private String paste() {
        try {
            String text = bridge.readClipboard();
            return text == null ? "" : text.trim();
        } catch (RuntimeException e) {
            note(t("read.failed"), true);
            return null;
        }
    }

    private void copy(String text, String success) {
        try {
            if (text.isEmpty()) return;
            bridge.writeClipboard(text);
            note(success, false);
        } catch (RuntimeException e) {
            note(t("write.failed"), true);
        }
    }

    private void note(String text, boolean error) {
        message = text;
        messageState = session.state();
        problem = error;
        until = System.nanoTime() + TimeUnit.SECONDS.toNanos(4);
    }

    private boolean activeMessage(String state) {
        return !message.isEmpty() && state.equals(messageState) && System.nanoTime() < until;
    }

    private void hint(Layout ui, int y, String state, String fallback) {
        boolean active = activeMessage(state);
        ui.note(y, active ? message : fallback, active ? (problem ? ERROR : GREEN) : GRAY);
    }

    private String failure(String s) {
        switch (s) {
            case "TIMEOUT":
                return t("timeout");
            case "CLOSED":
                return t("ended");
            case "UNREACHABLE":
                return t("unreachable");
            default:
                return t("error");
        }
    }

    enum Style {
        TITLE, TEXT, NOTE, BUSY, WARNING, INPUT, BACK, LINK, ACTION, PRIMARY, DANGER, CONFIRM,
        SWITCH, CHOICE, NAV, CODE, BADGE, TOTAL, COLUMNS, PLAYER, ROUTE, VALUE, STATUS, ADDRESS, SCROLL, SEARCH,
        TAB, NODE
    }

    private enum JoinPrompt {
        CHOOSE,
        CONFIRM_DISCONNECT,
        RETURNED
    }

    private enum Page {
        ROOM,
        ADVANCED,
        NODES,
        RESET_NODES,
        GUESTS
    }

    public interface Bridge {
        String readClipboard();

        void writeClipboard(String text);

        void back();

        default boolean needsLan() {
            return false;
        }

        default void openLan() {
        }

        default boolean showJoinPrompt() {
            return false;
        }

        default boolean isCurrentMenu() {
            return true;
        }

        boolean connectToWorld(int port);

        String languageCode();
    }

    public static final class Control {
        public final String id;
        public final String text;
        public final int x;
        public final int y;
        public final int width;
        public final int height;
        public final int maxLength;
        public final int color;
        public final boolean enabled;
        public final boolean label;
        final Style style;
        String hint = "";
        String value = "";
        String upText = "—";
        String downText = "—";
        boolean on;
        int thumbTop;
        int thumbHeight;
        Room.Visitor peer;
        NodeStat[] stats;

        Control(String id, String text, int x, int y, int width, int height, Style style, int color, boolean enabled) {
            this.id = id;
            this.text = text;
            this.x = x;
            this.y = y;
            this.width = width;
            this.height = height;
            this.style = style;
            this.maxLength = style != Style.INPUT ? 0 : "guestSearch".equals(id) ? 64 : Room.CODE_LENGTH;
            this.color = color;
            this.label = color != 0;
            this.enabled = enabled;
        }

        Control values(String hint, String value) {
            this.hint = hint;
            this.value = value;
            return this;
        }

        boolean hasCountdown() {
            return "declineJoin".equals(id) || "confirmDecline".equals(id);
        }

        Control peer(Room.Visitor visitor) {
            this.peer = visitor;
            if (style == Style.TOTAL || style == Style.PLAYER) {
                if (visitor != null) {
                    upText = MenuPainter.amount(visitor.upRate) + "/s";
                    downText = MenuPainter.amount(visitor.downRate) + "/s";
                }
                if (style == Style.TOTAL) {
                    value = visitor == null ? "—"
                            : MenuPainter.amount("up".equals(id) ? visitor.uploaded : visitor.downloaded);
                }
            }
            return this;
        }

        @Override
        public boolean equals(Object obj) {
            if (!(obj instanceof Control)) return false;
            Control b = (Control) obj;
            return id.equals(b.id) && text.equals(b.text) && x == b.x && y == b.y && height == b.height
                    && width == b.width && style == b.style && color == b.color && enabled == b.enabled
                    && value.equals(b.value) && hint.equals(b.hint) && on == b.on;
        }

        @Override
        public int hashCode() {
            return Objects.hash(id, text, x, y, width, height, style, color, enabled, value, hint, on);
        }
    }

    static final class NodeStat {
        final String label;
        final String value;
        final boolean available;

        NodeStat(String label, String value, boolean available) {
            this.label = label;
            this.value = value;
            this.available = available;
        }

        static NodeStat[] summary(Translations l, int signals, boolean stun, boolean ipv6, int relays) {
            return new NodeStat[]{
                    new NodeStat(l.text("nodes.signal.short"), Integer.toString(signals), signals > 0),
                    new NodeStat("STUN", l.text(stun ? "yes" : "no"), stun),
                    new NodeStat("IPv6", l.text(ipv6 ? "yes" : "no"), ipv6),
                    new NodeStat(l.text("stats.relay"), Integer.toString(relays), relays > 0)
            };
        }
    }

    static class Session {
        private static final long CHOICE_TIME = TimeUnit.SECONDS.toNanos(15);
        final ClientSettings settings;
        volatile LoginAttempt login;
        boolean hosting;
        private Room room;
        private RoomPanel joining;
        private boolean leftJoinScreen;
        private JoinPrompt prompt;
        private long expiresAt;

        Session() {
            this(new ClientSettings());
        }

        Session(ClientSettings settings) {
            this.settings = settings;
        }

        void open(int port, String code) {
            close();
            GuestLog.INSTANCE.level(settings.level());
            room = code == null ? Room.host(port, settings.relayOnly(), GuestLog.INSTANCE)
                    : Room.join(code, settings.relayOnly(), GuestLog.INSTANCE);
            hosting = code == null;
        }

        void close() {
            login = null;
            joining = null;
            leftJoinScreen = false;
            prompt = null;
            if (room != null) {
                room.close();
            }
            room = null;
            hosting = false;
        }

        String state() {
            return room == null ? "IDLE" : room.state();
        }

        String code() {
            return room.code();
        }

        String invitation() {
            return room.invitation();
        }

        int port() {
            return room.port();
        }

        boolean reply(String text) {
            return room.applyReply(text);
        }

        long now() {
            return System.nanoTime();
        }

        int secondsLeft() {
            long remaining = expiresAt - now();
            return remaining <= 0 ? 0 : (int) TimeUnit.NANOSECONDS.toSeconds(remaining - 1) + 1;
        }

        private void decline(RoomPanel target) {
            close();
            if (target.bridge.isCurrentMenu()) {
                target.bridge.back();
            }
        }

        private void confirmDisconnect(RoomPanel target) {
            if (secondsLeft() == 0 || !"READY".equals(state()) || !target.bridge.isCurrentMenu()) {
                decline(target);
                return;
            }
            if (prompt == JoinPrompt.CHOOSE) {
                expiresAt += CHOICE_TIME;
            }
            prompt = JoinPrompt.CONFIRM_DISCONNECT;
        }

        // Background joins require confirmation before login
        boolean tickJoin() {
            LoginAttempt attempt = login;
            if (attempt != null) {
                Room.Visitor link = connection();
                if (attempt.finished(state(), link == null ? 0 : link.downloaded)) {
                    login = null;
                }
            }
            if (joining == null) return false;
            String phase = state();
            RoomPanel target = joining;
            if (prompt != null) {
                if (!"READY".equals(phase) || secondsLeft() <= 0 || !target.bridge.isCurrentMenu()) {
                    decline(target);
                }
                return false;
            }
            if (!hosting && ("STARTING".equals(phase) || "JOINING".equals(phase))) return false;
            if (!hosting && "READY".equals(phase) && target.confirming) return false;
            if (!hosting && "READY".equals(phase) && (leftJoinScreen || !target.bridge.isCurrentMenu())) {
                prompt = JoinPrompt.CHOOSE;
                expiresAt = now() + CHOICE_TIME;
                // Opening the prompt immediately rebinds the login target
                try {
                    if (!target.bridge.showJoinPrompt()) {
                        close();
                    }
                } catch (RuntimeException unavailable) {
                    close();
                }
                return false;
            }
            return startLogin(target);
        }

        private boolean startLogin(RoomPanel target) {
            joining = null;
            prompt = null;
            leftJoinScreen = false;
            if (hosting || !"READY".equals(state())) return false;
            try {
                int listenerPort = port();
                login = new LoginAttempt(listenerPort);
                if (target.bridge.connectToWorld(listenerPort)) return true;
            } catch (RuntimeException unavailable) {
                // Close the listener if vanilla cannot start login
            }
            close();
            target.note(target.t("join.unavailable"), true);
            return false;
        }

        Room.Visitor connection() {
            return room == null ? null : room.connection();
        }

        List<Room.Visitor> visitors() {
            return room.visitors();
        }

        boolean paused() {
            return room.paused();
        }

        void pause(boolean value) {
            room.pause(value);
        }

        void disconnect(long id) {
            room.disconnect(id);
        }

        boolean toggleRelay() {
            boolean saved = settings.setRelayOnly(!settings.relayOnly());
            if (room != null) {
                room.relayOnly(settings.relayOnly());
            }
            return saved;
        }

        boolean cycleLog() {
            ClientSettings.Level[] levels = ClientSettings.Level.values();
            boolean saved = settings.setLevel(levels[(settings.level().ordinal() + 1) % levels.length]);
            GuestLog.INSTANCE.level(settings.level());
            return saved;
        }

        String paths(Translations l) {
            return l.text("paths", room.directCount(), room.relayedCount());
        }

        Status nodeStatus(Category category) {
            return NodeDirectory.status(category);
        }

        void testNodes(Category category, boolean quick) {
            if (quick) {
                NodeDirectory.quickTest(category);
            } else {
                NodeDirectory.test(category);
            }
        }

        void updateNodes(Category category) {
            NodeDirectory.update(category);
        }

        void resetNodes(Category category) {
            NodeDirectory.reset(category);
        }

        void cancelNodes(Category category) {
            NodeDirectory.cancel(category);
        }

        NodeStat[] network(Translations l) {
            return NodeStat.summary(l, room.signalCount(), room.stunAvailable(), room.ipv6Available(), room.relayCount());
        }
    }

    // Positions are relative to the centre of the screen in GUI pixels
    private static final class Layout {
        private static final int[] METRIC_X = {-139, -96, -37, 22, 77, 142};
        final List<Control> controls = new ArrayList<>();
        boolean preferred;

        Control label(String id, String text, int x, int y, int w, int h, Style style, int color) {
            Control item = new Control(id, text, x, y, w, h, style, color, false);
            controls.add(item);
            return item;
        }

        Control add(String id, String text, int x, int y, int w, int h, Style style, boolean enabled) {
            Control item = new Control(id, text, x, y, w, h, style, 0, enabled);
            controls.add(item);
            return item;
        }

        Control title(String key, String text) {
            return label("title." + key, text, -134, -102, 177, 24, Style.TITLE, WHITE);
        }

        void metric(int column, String name, String value, int color) {
            int x = preferred ? METRIC_X[column] : -139 + 71 * Math.max(0, column - 1);
            int width = preferred ? METRIC_X[column + 1] - x - 3 : 65;
            label("metric" + column, name, x, -45, width, 25, Style.VALUE, color).value = value;
        }

        void scroll(String name, int top, int rowHeight, int rows, int count, int first) {
            if (count <= rows) return;
            int height = rowHeight * rows;
            Control bar = label("scroll", name, 139, top, 3, height, Style.SCROLL, GRAY);
            bar.thumbHeight = Math.max(8, height * rows / count);
            bar.thumbTop = (int) Math.round((double) first * (height - bar.thumbHeight) / (count - rows));
        }

        void note(int y, String text, int color) {
            label("note" + y, text, -136, y, 272, 19, Style.NOTE, color);
        }

        void main(int y, String id, String text) {
            add(id, text, -132, y, 264, 24, Style.PRIMARY, true);
        }

        void top(String id, String text) {
            boolean settings = "advanced".equals(id);
            int width = settings ? 82 : 64;
            add(id, text, 132 - width, -101, width, 22, settings ? Style.LINK : Style.BACK, true);
        }

        void back(String id, String text) {
            add(id, text, -132, 76, 92, 22, Style.BACK, true);
        }

        void end(String id, String text) {
            add(id, text, 40, 76, 92, 22, Style.DANGER, true);
        }

        void action(String id, String text, int x, int y, int w, boolean enabled) {
            add(id, text, x, y, w, 20, Style.ACTION, enabled);
        }
    }
}
