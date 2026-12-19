package cn.gtemc.p2ponline.net;

import cn.gtemc.p2ponline.net.NodeDirectory.Category;

import java.io.IOException;
import java.util.*;

final class EasyTierFeed {
    static final String RUIXUAN = "https://ruixuan.online/uptime/easytierv2/api/nodes";
    static final String QTET = "https://info.qtet.cn/uptime/api/status-page/easytier";
    static final String QICWKEN = "https://upt.qicwken.cn/api/status-page/easytier";
    static final String UPTIME = "https://uptime.qtet.cn/api/status-page/qteasytier";
    static final List<String> URLS = Collections.unmodifiableList(Arrays.asList(RUIXUAN, QTET, QICWKEN, UPTIME));
    static final int LIMIT = 256 * 1024;

    private final Category kind;
    final Set<String> nodes = new LinkedHashSet<>();
    final Set<String> denied = new HashSet<>();
    private boolean listed;

    private EasyTierFeed(Category kind) {
        this.kind = kind;
    }

    static EasyTierFeed read(String url, String json, Category kind, Collection<String> known) throws IOException {
        if (json == null || json.length() > LIMIT) throw new IOException("Invalid EasyTier directory size");
        Map<String, Object> root = Json.map(Json.parse(json));
        if (root == null) throw new IOException("Invalid EasyTier directory");
        EasyTierFeed feed = new EasyTierFeed(kind);
        if (RUIXUAN.equals(url)) feed.ruixuan(root);
        else feed.statusPage(url, root, known);
        feed.nodes.removeAll(feed.denied);
        if (!feed.listed && feed.nodes.isEmpty() && feed.denied.isEmpty()) {
            throw new IOException("No usable EasyTier endpoints");
        }
        return feed;
    }

    private void ruixuan(Map<String, Object> root) throws IOException {
        Map<String, Object> data = Json.map(root.get("data"));
        Map<String, Object> list = data == null ? null : Json.map(data.get("nodes"));
        List<Object> items = list == null ? null : Json.list(list.get("items"));
        List<Object> groups = data == null ? null : Json.list(data.get("groups"));
        if (!Boolean.TRUE.equals(root.get("success")) || items == null || groups == null) {
            throw new IOException("Missing EasyTier nodes");
        }
        Set<Long> domestic = new HashSet<>();
        for (Object value : groups) {
            Map<String, Object> group = Json.map(value);
            if (group == null || !"国内".equals(group.get("name"))) continue;
            List<Object> ids = Json.list(group.get("node_ids"));
            if (ids == null) continue;
            for (Object id : ids) {
                if (id instanceof Long && (Long) id > 0) domestic.add((Long) id);
            }
        }
        for (Object item : items) {
            Map<String, Object> node = Json.map(item);
            if (node == null || !domestic.contains(node.get("id"))
                    || !"easytier".equals(node.get("monitor_type"))) continue;
            String endpoint = endpoint(Json.string(node.get("address")));
            if (endpoint == null) continue;
            if (kind == Category.RELAY && !Boolean.TRUE.equals(node.get("allow_relay"))) {
                denied.add(endpoint);
            } else {
                nodes.add(endpoint);
            }
        }
    }

    private void statusPage(String url, Map<String, Object> root, Collection<String> known) throws IOException {
        List<Object> groups = Json.list(root.get("publicGroupList"));
        if (groups == null) throw new IOException("Missing EasyTier monitor groups");
        for (Object entry : groups) {
            Map<String, Object> group = Json.map(entry);
            if (group == null) continue;
            String name = Json.string(group.get("name"));
            boolean foreign = QICWKEN.equals(url) && "EasyTier Node [国外]".equals(name);
            boolean recommended = QICWKEN.equals(url) && "EasyTier Node [推荐]".equals(name);
            if (!foreign && !recommended && !(QICWKEN.equals(url) && "EasyTier Node [国内]".equals(name))
                    && !(QTET.equals(url) && "社区公共节点".equals(name))
                    && !(UPTIME.equals(url) && "国内节点".equals(name))) continue;
            List<Object> monitors = Json.list(group.get("monitorList"));
            if (monitors == null) continue;
            for (Object item : monitors) {
                Map<String, Object> node = Json.map(item);
                if (node == null || !"port".equals(node.get("type"))) continue;
                String label = Json.string(node.get("name"));
                if (label == null || label.contains("*")) continue;
                if (QTET.equals(url)) {
                    community(label);
                    continue;
                }
                String endpoint = endpoint(label);
                if (endpoint == null) continue;
                // Monitor listings alone do not establish relay permission or the region of recommended nodes
                listed = true;
                if (foreign) denied.add(endpoint);
                else if (known.contains(endpoint) || !recommended && kind != Category.RELAY) nodes.add(endpoint);
            }
        }
    }

    private void community(String label) {
        if (label.startsWith("[我的]")) label = label.substring("[我的]".length());
        int split = label.indexOf('（');
        String endpoint = endpoint(split < 0 ? label : label.substring(0, split));
        if (endpoint == null) return;
        listed = true;
        if (kind != Category.RELAY) {
            nodes.add(endpoint);
        } else if (label.contains("禁中转") || label.contains("禁止中转")) {
            denied.add(endpoint);
        } else if (label.endsWith(" / 可中转）") || label.endsWith(" / 限速中转）")) {
            nodes.add(endpoint);
        }
    }

    private String endpoint(String address) {
        if (address == null || address.length() > 265 || address.chars().anyMatch(c -> c > 127)) return null;
        address = address.toLowerCase(Locale.ROOT);
        if (!address.startsWith("tcp://") && !(kind == Category.STUN && address.startsWith("udp://"))) return null;
        String hostPort = address.substring(6);
        if (!valid(hostPort)) return null;
        return (kind == Category.STUN ? Stun.EASYTIER : "tcp://") + hostPort;
    }

    static boolean valid(String hostPort) {
        return NodeCatalog.validHostPort(hostPort)
                && Integer.parseInt(hostPort.substring(hostPort.indexOf(':') + 1)) >= 1024;
    }
}
