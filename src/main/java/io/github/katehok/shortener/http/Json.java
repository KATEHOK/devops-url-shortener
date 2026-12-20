package io.github.katehok.shortener.http;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public final class Json {

    private static final Pattern NUMBER = Pattern.compile("-?(0|[1-9]\\d*)(\\.\\d+)?([eE][+-]?\\d+)?");
    private static final Pattern INTEGER = Pattern.compile("-?(0|[1-9]\\d*)");
    private static final int MAX_DEPTH = 32;

    private final String src;
    private int pos;
    private int depth;

    private Json(String src) {
        this.src = src;
    }

    public static Map<String, Object> parseObject(String src) {
        Json json = new Json(src);
        json.skipSpaces();
        Map<String, Object> obj = json.object();
        json.skipSpaces();
        if (json.pos != src.length()) throw json.error("Unexpected data after object");
        return obj;
    }

    public static String write(Object val) {
        StringBuilder sb = new StringBuilder();
        write(sb, val);
        return sb.toString();
    }

    private static void write(StringBuilder sb, Object val) {
        if (val == null) {
            sb.append("null");
        } else if (val instanceof String txt) {
            writeString(sb, txt);
        } else if (val instanceof Number || val instanceof Boolean) {
            sb.append(val);
        } else if (val instanceof Map<?, ?> map) {
            sb.append('{');
            boolean first = true;
            for (Map.Entry<?, ?> entry : map.entrySet()) {
                if (!first) sb.append(',');
                first = false;
                writeString(sb, String.valueOf(entry.getKey()));
                sb.append(':');
                write(sb, entry.getValue());
            }
            sb.append('}');
        } else if (val instanceof List<?> list) {
            sb.append('[');
            for (int i = 0; i < list.size(); ++i) {
                if (i > 0) sb.append(',');
                write(sb, list.get(i));
            }
            sb.append(']');
        } else {
            throw new IllegalArgumentException("Can't write " + val.getClass().getSimpleName() + " as JSON");
        }
    }

    private static void writeString(StringBuilder sb, String txt) {
        sb.append('"');
        for (int i = 0; i < txt.length(); ++i) {
            char ch = txt.charAt(i);
            switch (ch) {
                case '"':
                    sb.append("\\\"");
                    break;
                case '\\':
                    sb.append("\\\\");
                    break;
                case '\n':
                    sb.append("\\n");
                    break;
                case '\r':
                    sb.append("\\r");
                    break;
                case '\t':
                    sb.append("\\t");
                    break;
                default:
                    if (ch < 0x20) sb.append(String.format("\\u%04x", (int) ch));
                    else sb.append(ch);
            }
        }
        sb.append('"');
    }

    private IllegalArgumentException error(String txt) {
        return new IllegalArgumentException(txt + " at position " + pos);
    }

    private void skipSpaces() {
        while (pos < src.length() && " \t\r\n".indexOf(src.charAt(pos)) >= 0) ++pos;
    }

    private void expect(char ch) {
        if (pos >= src.length() || src.charAt(pos) != ch) throw error("Expected '" + ch + "'");
        ++pos;
    }

    private void enter(char ch) {
        expect(ch);
        if (++depth > MAX_DEPTH) throw error("Too deep nesting");
        skipSpaces();
    }

    private boolean tryLeave(char ch) {
        if (pos >= src.length() || src.charAt(pos) != ch) return false;
        ++pos;
        --depth;
        return true;
    }

    private boolean tryComma() {
        skipSpaces();
        if (pos >= src.length() || src.charAt(pos) != ',') return false;
        ++pos;
        return true;
    }

    private List<Object> array() {
        List<Object> list = new ArrayList<>();
        enter('[');
        if (tryLeave(']')) return list;
        do {
            skipSpaces();
            list.add(value());
        } while (tryComma());
        if (!tryLeave(']')) throw error("Expected ']'");
        return list;
    }

    private Map<String, Object> object() {
        Map<String, Object> obj = new LinkedHashMap<>();
        enter('{');
        if (tryLeave('}')) return obj;
        while (true) {
            skipSpaces();
            String key = string();
            if (obj.containsKey(key)) throw error("Duplicate key " + key);
            skipSpaces();
            expect(':');
            skipSpaces();
            obj.put(key, value());
            if (tryComma()) continue;
            if (!tryLeave('}')) throw error("Expected '}'");
            return obj;
        }
    }

    private Object value() {
        if (pos >= src.length()) throw error("Expected value");
        char ch = src.charAt(pos);
        if (ch == '"') return string();
        if (src.startsWith("true", pos)) {
            pos += 4;
            return true;
        }
        if (src.startsWith("false", pos)) {
            pos += 5;
            return false;
        }
        if (src.startsWith("null", pos)) {
            pos += 4;
            return null;
        }
        if (ch == '{') return object();
        if (ch == '[') return array();
        return number();
    }

    private Object number() {
        Matcher matcher = NUMBER.matcher(src).region(pos, src.length());
        if (!matcher.lookingAt()) throw error("Expected value");
        String txt = matcher.group();
        pos = matcher.end();
        if (!INTEGER.matcher(txt).matches()) return Double.parseDouble(txt);
        try {
            return Long.parseLong(txt);
        } catch (NumberFormatException e) {
            return Double.parseDouble(txt);
        }
    }

    private String string() {
        expect('"');
        StringBuilder sb = new StringBuilder();
        while (true) {
            if (pos >= src.length()) throw error("Unterminated string");
            char ch = src.charAt(pos++);
            if (ch == '"') return sb.toString();
            if (ch < 0x20) throw error("Control character in string");
            if (ch != '\\') {
                sb.append(ch);
                continue;
            }
            if (pos >= src.length()) throw error("Unterminated string");
            char esc = src.charAt(pos++);
            switch (esc) {
                case '"':
                case '\\':
                case '/':
                    sb.append(esc);
                    break;
                case 'b':
                    sb.append('\b');
                    break;
                case 'f':
                    sb.append('\f');
                    break;
                case 'n':
                    sb.append('\n');
                    break;
                case 'r':
                    sb.append('\r');
                    break;
                case 't':
                    sb.append('\t');
                    break;
                case 'u':
                    sb.append(unicode());
                    break;
                default:
                    throw error("Bad escape \\" + esc);
            }
        }
    }

    private char unicode() {
        if (pos + 4 > src.length()) throw error("Bad unicode escape");
        String hex = src.substring(pos, pos + 4);
        if (!hex.matches("[0-9a-fA-F]{4}")) throw error("Bad unicode escape");
        pos += 4;
        return (char) Integer.parseInt(hex, 16);
    }
}
