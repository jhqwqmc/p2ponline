package cn.gtemc.p2ponline.net;

import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

final class Json {
    private static final Pattern NUMBER = Pattern.compile("-?(?:0|[1-9][0-9]*)(?:\\.[0-9]+)?(?:[eE][+-]?[0-9]+)?");
    private static final String ESCAPE = "\"\\\b\f\n\r\t";
    private static final String ESCAPED = "\"\\bfnrt";
    private final String text;
    private int pos;
    private int items;

    private Json(String text) {
        this.text = text;
    }

    static Object parse(String text) throws IOException {
        if (text == null || text.length() > 512 * 1024) {
            throw new IOException("Invalid JSON size");
        }
        Json reader = new Json(text);
        Object value = reader.value(0);
        reader.space();
        if (reader.pos != text.length()) throw reader.invalid();
        return value;
    }

    static String string(Object value) {
        return value instanceof String ? (String) value : null;
    }

    @SuppressWarnings("unchecked")
    static Map<String, Object> map(Object value) {
        return value instanceof Map ? (Map<String, Object>) value : null;
    }

    @SuppressWarnings("unchecked")
    static List<Object> list(Object value) {
        return value instanceof List ? (List<Object>) value : null;
    }

    static Map<String, Object> object(Object... pairs) {
        if (pairs.length % 2 != 0) {
            throw new IllegalArgumentException("Expected key/value pairs");
        }
        Map<String, Object> result = new LinkedHashMap<>();
        for (int i = 0; i < pairs.length; i += 2) {
            result.put((String) pairs[i], pairs[i + 1]);
        }
        return result;
    }

    static String stringify(Object value) {
        StringBuilder out = new StringBuilder();
        write(value, out);
        return out.toString();
    }

    private static void write(Object value, StringBuilder out) {
        if (value instanceof String) {
            String s = (String) value;
            out.append('"');
            for (int i = 0; i < s.length(); i++) {
                char c = s.charAt(i);
                int e = ESCAPE.indexOf(c);
                if (e >= 0) {
                    out.append('\\').append(ESCAPED.charAt(e));
                } else if (c < 32) {
                    out.append("\\u00").append(Character.forDigit(c >> 4, 16)).append(Character.forDigit(c & 15, 16));
                } else {
                    out.append(c);
                }
            }
            out.append('"');
        } else if (value instanceof Map) {
            out.append('{');
            boolean first = true;
            for (Map.Entry<?, ?> e : ((Map<?, ?>) value).entrySet()) {
                if (!first) {
                    out.append(',');
                }
                write((String) e.getKey(), out);
                out.append(':');
                write(e.getValue(), out);
                first = false;
            }
            out.append('}');
        } else if (value instanceof List) {
            out.append('[');
            boolean first = true;
            for (Object child : (List<?>) value) {
                if (!first) {
                    out.append(',');
                }
                write(child, out);
                first = false;
            }
            out.append(']');
        } else if (value == null || value instanceof Boolean ||
                value instanceof Number && Double.isFinite(((Number) value).doubleValue())) {
            out.append(value);
        } else {
            throw new IllegalArgumentException("Unsupported JSON value");
        }
    }

    private Object value(int depth) throws IOException {
        space();
        if (depth > 24 || ++items > 32768 || pos == text.length()) {
            throw invalid();
        }
        if (take('{')) {
            Map<String, Object> fields = new LinkedHashMap<>();
            space();
            if (!take('}')) {
                do {
                    space();
                    String key = quoted();
                    space();
                    if (fields.containsKey(key) || !take(':')) {
                        throw invalid();
                    }
                    fields.put(key, value(depth + 1));
                    space();
                } while (take(','));
                if (!take('}')) throw invalid();
            }
            return fields;
        }
        if (take('[')) {
            List<Object> values = new ArrayList<>();
            space();
            if (!take(']')) {
                do {
                    values.add(value(depth + 1));
                    space();
                } while (take(','));
                if (!take(']')) throw invalid();
            }
            return values;
        }
        if (text.charAt(pos) == '"') return quoted();
        if (text.startsWith("true", pos)) {
            pos += 4;
            return Boolean.TRUE;
        }
        if (text.startsWith("false", pos)) {
            pos += 5;
            return Boolean.FALSE;
        }
        if (text.startsWith("null", pos)) {
            pos += 4;
            return null;
        }
        Matcher matcher = NUMBER.matcher(text).region(pos, text.length());
        if (!matcher.lookingAt() || matcher.end() - pos > 64) {
            throw invalid();
        }
        String number = matcher.group();
        pos = matcher.end();
        try {
            if (number.indexOf('.') < 0 && number.indexOf('e') < 0 && number.indexOf('E') < 0) {
                return Long.valueOf(number);
            }
            double d = Double.parseDouble(number);
            if (Double.isFinite(d)) return d;
        } catch (NumberFormatException invalid) {
            throw invalid();
        }
        throw invalid();
    }

    private String quoted() throws IOException {
        if (!take('"')) throw invalid();
        StringBuilder result = new StringBuilder();
        while (pos < text.length()) {
            char c = text.charAt(pos++);
            if (c == '"') {
                if (result.length() > 0 && Character.isHighSurrogate(result.charAt(result.length() - 1))) {
                    throw invalid();
                }
                return result.toString();
            }
            if (c < ' ') throw invalid();
            if (c == '\\') {
                if (pos == text.length()) throw invalid();
                char code = text.charAt(pos++);
                if (code == 'u') {
                    int unit = 0;
                    for (int i = 0; i < 4; i++) {
                        if (pos == text.length()) throw invalid();
                        char hex = text.charAt(pos++);
                        int digit = Character.digit(hex, 16);
                        if (hex > 127 || digit < 0) {
                            throw invalid();
                        }
                        unit = unit * 16 + digit;
                    }
                    c = (char) unit;
                } else if (code == '/') {
                    c = '/';
                } else {
                    int e = ESCAPED.indexOf(code);
                    if (e < 0) throw invalid();
                    c = ESCAPE.charAt(e);
                }
            }
            boolean pending = result.length() > 0 && Character.isHighSurrogate(result.charAt(result.length() - 1));
            if (pending != Character.isLowSurrogate(c)) throw invalid();
            result.append(c);
        }
        throw invalid();
    }

    private void space() {
        while (pos < text.length() && " \n\r\t".indexOf(text.charAt(pos)) != -1) {
            pos++;
        }
    }

    private boolean take(char c) {
        if (pos == text.length() || text.charAt(pos) != c) return false;
        pos++;
        return true;
    }

    private IOException invalid() {
        return new IOException("Invalid JSON at offset " + pos);
    }
}
