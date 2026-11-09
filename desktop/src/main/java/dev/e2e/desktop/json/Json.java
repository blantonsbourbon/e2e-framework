package dev.e2e.desktop.json;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Minimal, dependency-free JSON reader for the agent-desktop envelope.
 * Produces {@code Map<String,Object>}, {@code List<Object>}, {@code String},
 * {@code Long}, {@code Double}, {@code Boolean} and {@code null}.
 * Unknown structure is preserved verbatim so callers can ignore optional
 * fields; malformed input fails fast with {@link ParseException}.
 */
public final class Json {

    private Json() {
    }

    /** Thrown when the input is not a single well-formed JSON value. */
    public static final class ParseException extends RuntimeException {
        public ParseException(String message) {
            super(message);
        }
    }

    private static final int MAX_DEPTH = 512;

    /** Parses {@code text} as exactly one JSON value; trailing content is an error. */
    public static Object parse(String text) {
        if (text == null) {
            throw new ParseException("input is null");
        }
        Parser p = new Parser(text);
        p.skipWhitespace();
        Object value = p.value(0);
        p.skipWhitespace();
        if (!p.atEnd()) {
            throw p.error("unexpected trailing characters");
        }
        return value;
    }

    /** Parses and requires a top-level JSON object. */
    @SuppressWarnings("unchecked")
    public static Map<String, Object> parseObject(String text) {
        Object v = parse(text);
        if (!(v instanceof Map)) {
            throw new ParseException("top-level JSON value is not an object");
        }
        return (Map<String, Object>) v;
    }

    public static boolean isObject(Object v) {
        return v instanceof Map;
    }

    @SuppressWarnings("unchecked")
    public static Map<String, Object> asObject(Object v) {
        return v instanceof Map ? (Map<String, Object>) v : null;
    }

    /** String value of {@code key}, or null when absent, null, or not a string. */
    public static String str(Map<String, Object> obj, String key) {
        Object v = obj == null ? null : obj.get(key);
        return v instanceof String s ? s : null;
    }

    /** Object value of {@code key}, or null when absent or not an object. */
    public static Map<String, Object> obj(Map<String, Object> obj, String key) {
        return asObject(obj == null ? null : obj.get(key));
    }

    /** Boolean value of {@code key}, or null when absent or not a boolean. */
    public static Boolean bool(Map<String, Object> obj, String key) {
        Object v = obj == null ? null : obj.get(key);
        return v instanceof Boolean b ? b : null;
    }

    /** List value of {@code key}, or null when absent or not a list. */
    public static List<Object> list(Map<String, Object> obj, String key) {
        return asList(obj == null ? null : obj.get(key));
    }

    public static boolean isList(Object v) {
        return v instanceof List;
    }

    @SuppressWarnings("unchecked")
    public static List<Object> asList(Object v) {
        return v instanceof List ? (List<Object>) v : null;
    }

    /** Numeric value of {@code key} as a double, or null when absent/not numeric. */
    public static Double num(Map<String, Object> obj, String key) {
        Object v = obj == null ? null : obj.get(key);
        if (v instanceof Number n) {
            return n.doubleValue();
        }
        if (v instanceof String s) {
            try {
                return Double.parseDouble(s);
            } catch (NumberFormatException e) {
                return null;
            }
        }
        return null;
    }

    private static final class Parser {
        private final String s;
        private int i;

        Parser(String s) {
            this.s = s;
        }

        ParseException error(String what) {
            return new ParseException(what + " at offset " + i);
        }

        boolean atEnd() {
            return i >= s.length();
        }

        char peek() {
            if (atEnd()) {
                throw error("unexpected end of input");
            }
            return s.charAt(i);
        }

        void skipWhitespace() {
            while (!atEnd()) {
                char c = s.charAt(i);
                if (c == ' ' || c == '\t' || c == '\n' || c == '\r') {
                    i++;
                } else {
                    return;
                }
            }
        }

        Object value(int depth) {
            if (depth > MAX_DEPTH) {
                throw error("nesting deeper than " + MAX_DEPTH);
            }
            char c = peek();
            return switch (c) {
                case '{' -> object(depth);
                case '[' -> array(depth);
                case '"' -> string();
                case 't' -> literal("true", Boolean.TRUE);
                case 'f' -> literal("false", Boolean.FALSE);
                case 'n' -> literal("null", null);
                default -> {
                    if (c == '-' || (c >= '0' && c <= '9')) {
                        yield number();
                    }
                    throw error("unexpected character '" + c + "'");
                }
            };
        }

        private Object literal(String word, Object result) {
            if (!s.startsWith(word, i)) {
                throw error("invalid literal");
            }
            i += word.length();
            return result;
        }

        private Map<String, Object> object(int depth) {
            i++; // '{'
            Map<String, Object> map = new LinkedHashMap<>();
            skipWhitespace();
            if (!atEnd() && peek() == '}') {
                i++;
                return map;
            }
            while (true) {
                skipWhitespace();
                if (peek() != '"') {
                    throw error("expected object key");
                }
                String key = string();
                skipWhitespace();
                if (peek() != ':') {
                    throw error("expected ':' after object key");
                }
                i++;
                skipWhitespace();
                map.put(key, value(depth + 1));
                skipWhitespace();
                char c = peek();
                if (c == ',') {
                    i++;
                    continue;
                }
                if (c == '}') {
                    i++;
                    return map;
                }
                throw error("expected ',' or '}' in object");
            }
        }

        private List<Object> array(int depth) {
            i++; // '['
            List<Object> list = new ArrayList<>();
            skipWhitespace();
            if (!atEnd() && peek() == ']') {
                i++;
                return list;
            }
            while (true) {
                skipWhitespace();
                list.add(value(depth + 1));
                skipWhitespace();
                char c = peek();
                if (c == ',') {
                    i++;
                    continue;
                }
                if (c == ']') {
                    i++;
                    return list;
                }
                throw error("expected ',' or ']' in array");
            }
        }

        private String string() {
            i++; // opening quote
            StringBuilder sb = new StringBuilder();
            while (true) {
                if (atEnd()) {
                    throw error("unterminated string");
                }
                char c = s.charAt(i++);
                if (c == '"') {
                    return sb.toString();
                }
                if (c == '\\') {
                    sb.append(escape());
                } else {
                    if (c < 0x20) {
                        throw error("unescaped control character in string");
                    }
                    sb.append(c);
                }
            }
        }

        private char escape() {
            if (atEnd()) {
                throw error("unterminated escape sequence");
            }
            char e = s.charAt(i++);
            return switch (e) {
                case '"' -> '"';
                case '\\' -> '\\';
                case '/' -> '/';
                case 'b' -> '\b';
                case 'f' -> '\f';
                case 'n' -> '\n';
                case 'r' -> '\r';
                case 't' -> '\t';
                case 'u' -> unicodeEscape();
                default -> throw error("invalid escape '\\" + e + "'");
            };
        }

        private char unicodeEscape() {
            if (i + 4 > s.length()) {
                throw error("truncated \\u escape");
            }
            int cp = 0;
            for (int k = 0; k < 4; k++) {
                char h = s.charAt(i++);
                int d = Character.digit(h, 16);
                if (d < 0) {
                    throw error("invalid hex digit in \\u escape");
                }
                cp = (cp << 4) | d;
            }
            return (char) cp;
        }

        private Number number() {
            int start = i;
            if (peek() == '-') {
                i++;
            }
            if (atEnd()) {
                throw error("truncated number");
            }
            char c = peek();
            if (c == '0') {
                i++;
            } else if (c >= '1' && c <= '9') {
                while (!atEnd() && isDigit(peek())) {
                    i++;
                }
            } else {
                throw error("invalid number");
            }
            boolean floating = false;
            if (!atEnd() && peek() == '.') {
                floating = true;
                i++;
                if (atEnd() || !isDigit(peek())) {
                    throw error("invalid fraction in number");
                }
                while (!atEnd() && isDigit(peek())) {
                    i++;
                }
            }
            if (!atEnd() && (peek() == 'e' || peek() == 'E')) {
                floating = true;
                i++;
                if (!atEnd() && (peek() == '+' || peek() == '-')) {
                    i++;
                }
                if (atEnd() || !isDigit(peek())) {
                    throw error("invalid exponent in number");
                }
                while (!atEnd() && isDigit(peek())) {
                    i++;
                }
            }
            String text = s.substring(start, i);
            try {
                return floating ? (Number) Double.parseDouble(text)
                        : (Number) Long.parseLong(text);
            } catch (NumberFormatException e) {
                throw error("number out of range: " + text);
            }
        }

        private static boolean isDigit(char c) {
            return c >= '0' && c <= '9';
        }
    }
}
