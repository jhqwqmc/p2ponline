package cn.gtemc.p2ponline.net;

import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

final class BrokerListing {
    private static final Pattern ADDRESS = Pattern.compile(
            "`([^`]+)`|\\[`([^`]+)`\\]\\(https?://[a-z0-9.-]+(?:/[^\\s)]*)?\\)");
    private static final Pattern PORT = Pattern.compile("(?:`([0-9]{1,5})`|([0-9]{1,5}))\\s*\\(([^()]*)\\)");
    private static final Pattern LOGIN = Pattern.compile(
            "\\b(?:user\\s*name|password|credentials?|sign[ -]?up|log[ -]?in|requires? (?:an? )?"
                    + "(?:registration|account|authentication|client certificate)|(?<!no )"
                    + "(?:authentication|registration|client certificate) required)\\b");

    private BrokerListing() {
    }

    static Set<String> parse(String text) {
        Set<String> entries = new LinkedHashSet<>();
        if (text == null || text.length() > 256 * 1024 || text.indexOf('\0') >= 0) {
            return entries;
        }
        String host = null;
        String ports = null;
        boolean restricted = false;
        // mqtt.org uses two-column tables with optional outer pipes
        for (String row : text.split("\\r\\n?|\\n")) {
            String line = row.trim().toLowerCase(Locale.ROOT);
            if (line.startsWith("|")) {
                line = line.substring(1).trim();
            }
            if (line.endsWith("|")) {
                line = line.substring(0, line.length() - 1).trim();
            }
            int split = line.indexOf('|');
            String field = split < 0 ? "" : line.substring(0, split).trim();
            String value = line.substring(split + 1).trim();
            if ("_address_".equals(field) || "field".equals(field) || "***".equals(line)) {
                if (!restricted) {
                    append(entries, host, ports);
                }
                host = null;
                ports = null;
                restricted = false;
                if ("_address_".equals(field)) {
                    Matcher match = ADDRESS.matcher(value);
                    if (match.matches()) {
                        host = match.group(1) != null ? match.group(1) : match.group(2);
                    }
                }
            } else if ("_port_".equals(field)) {
                ports = value;
            } else if ("_username_".equals(field) || "_password_".equals(field) || "_credentials_".equals(field)
                    || "_info_".equals(field) && LOGIN.matcher(value).find()) {
                restricted = true;
            }
        }
        if (!restricted) {
            append(entries, host, ports);
        }
        return entries;
    }

    private static void append(Set<String> entries, String host, String ports) {
        if (!NodeCatalog.domain(host) || ports == null) return;
        for (String option : ports.split(",")) {
            Matcher item = PORT.matcher(option.trim());
            if (!item.matches()) continue;
            String port = item.group(1) != null ? item.group(1) : item.group(2);
            if (!NodeCatalog.validPort(port)) continue;
            String kind = item.group(3).replace(" ", "").replace("\t", "");
            switch (kind) {
                case "tls":
                case "ssl":
                case "mqtts":
                case "mqtt+ssl":
                case "mqtt+tls":
                case "mqttoverssl":
                case "mqttovertls":
                    entries.add("mqtts://" + host + ":" + port);
                    break;
                case "wss":
                case "securewebsocket":
                case "securewebsockets":
                case "websocket+ssl":
                case "websockets+ssl":
                case "websocket+tls":
                case "websockets+tls":
                    // The wiki lists only the WSS port, so use the conventional /mqtt path
                    entries.add("wss://" + host + ":" + port + "/mqtt");
                    break;
                case "ws":
                case "websocket":
                case "websockets":
                    entries.add("ws://" + host + ":" + port + "/mqtt");
                    break;
                case "tcp":
                case "mqtt":
                case "mqtt/tcp":
                    if (!ports.contains("client certificate")) {
                        entries.add("mqtt://" + host + ":" + port);
                    }
                    break;
                default:
                    // Skip ports with unknown protocols or authentication requirements
            }
        }
    }
}
