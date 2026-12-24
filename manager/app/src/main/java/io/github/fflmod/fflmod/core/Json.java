package io.github.fflmod.fflmod.core;

import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** A small JSON reader: Map, List, String, Double, Boolean or null. (org.json exists only on Android; the tests run on a PC.) */
public final class Json {
    private final String s;
    private int i, depth;
    private Json(String s) { this.s = s; }

    public static Object parse(String text) throws IOException {
        Json j = new Json(text.startsWith("\uFEFF") ? text.substring(1) : text);
        Object v = j.value();
        j.space();
        if (j.i < j.s.length()) throw j.bad("text after the end");
        return v;
    }

    private IOException bad(String what) {
        int line = 1;
        for (int k = 0; k < Math.min(i, s.length()); k++) if (s.charAt(k) == '\n') line++;
        return new IOException("line " + line + ": " + what);
    }
    private void space() { while (i < s.length() && " \t\r\n".indexOf(s.charAt(i)) >= 0) i++; }
    private char peek() throws IOException { space(); if (i >= s.length()) throw bad("ends too early"); return s.charAt(i); }
    private void want(char c) throws IOException { if (peek() != c) throw bad("expected " + c + " but found " + s.charAt(i)); i++; }

    private Object value() throws IOException {
        if (++depth > 64) throw bad("nested too deeply");
        try {
            char c = peek();
            if (c == '{') {
                Map<String, Object> m = new LinkedHashMap<>();
                i++;
                if (peek() == '}') { i++; return m; }
                for (;;) {
                    if (peek() != '"') throw bad("expected a name in quotes");
                    String k = string();
                    want(':');
                    if (m.containsKey(k)) throw bad("\"" + k + "\" is there twice");
                    m.put(k, value());
                    if (peek() == ',') { i++; continue; }
                    want('}');
                    return m;
                }
            }
            if (c == '[') {
                List<Object> l = new ArrayList<>();
                i++;
                if (peek() == ']') { i++; return l; }
                for (;;) {
                    l.add(value());
                    if (peek() == ',') { i++; continue; }
                    want(']');
                    return l;
                }
            }
            if (c == '"') return string();
            int a = i;
            while (i < s.length() && ",]} \t\r\n:".indexOf(s.charAt(i)) < 0) i++;
            String w = s.substring(a, i);
            if (w.equals("true")) return true;
            if (w.equals("false")) return false;
            if (w.equals("null")) return null;
            if (!w.matches("-?[0-9]+(\\.[0-9]+)?([eE][-+]?[0-9]+)?")) throw bad("cannot read " + (w.length() > 20 ? w.substring(0, 20) : w));
            return Double.valueOf(w);
        } finally { depth--; }
    }

    private String string() throws IOException {
        StringBuilder b = new StringBuilder();
        for (i++; ; i++) {
            if (i >= s.length()) throw bad("a text has no closing quote");
            char c = s.charAt(i);
            if (c == '"') { i++; return b.toString(); }
            if (c < 32) throw bad("a line break inside a text; write \\n");
            if (c != '\\') { b.append(c); continue; }
            if (++i >= s.length()) throw bad("a text has no closing quote");
            c = s.charAt(i);
            int k = "\"\\/bfnrt".indexOf(c);
            if (k >= 0) b.append("\"\\/\b\f\n\r\t".charAt(k));
            else if (c == 'u' && i + 4 < s.length() && s.substring(i + 1, i + 5).matches("[0-9a-fA-F]{4}")) {
                b.append((char) Integer.parseInt(s.substring(i + 1, i + 5), 16));
                i += 4;
            } else throw bad("unknown \\" + c);
        }
    }
}
