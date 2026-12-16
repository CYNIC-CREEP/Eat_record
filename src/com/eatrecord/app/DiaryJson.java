package com.eatrecord.app;

import org.json.JSONObject;
import org.json.JSONTokener;
import java.util.HashMap;
import java.util.Map;

/** Shared indexing of serialized days, preserving untouched record bytes during a field update. */
final class DiaryJson {
    private DiaryJson() { }

    static Map<String, int[]> valueSpans(String raw) {
        try {
            Map<String, int[]> result = new HashMap<>();
            int cursor = space(raw, 0);
            if (cursor >= raw.length() || raw.charAt(cursor++) != '{') return null;
            cursor = space(raw, cursor);
            while (cursor < raw.length() && raw.charAt(cursor) != '}') {
                int keyEnd = quotedEnd(raw, cursor);
                String key = (String) new JSONTokener(raw.substring(cursor, keyEnd)).nextValue();
                cursor = space(raw, keyEnd);
                if (raw.charAt(cursor++) != ':') return null;
                int start = space(raw, cursor);
                int end = valueEnd(raw, start);
                result.put(key, new int[]{start, end});
                cursor = space(raw, end);
                if (raw.charAt(cursor) != ',') break;
                cursor = space(raw, cursor + 1);
            }
            if (cursor >= raw.length() || raw.charAt(cursor) != '}'
                    || space(raw, cursor + 1) != raw.length()) return null;
            return result;
        } catch (Exception invalid) {
            return null;
        }
    }

    static String replaceDay(String raw, String date, JSONObject day, Map<String, int[]> spans) {
        int[] range = spans.get(date);
        String replacement = day.toString();
        if (range != null) {
            return raw.substring(0, range[0]) + replacement + raw.substring(range[1]);
        }
        int insertion = space(raw, space(raw, 0) + 1);
        String separator = raw.charAt(insertion) == '}' ? "" : ",";
        return raw.substring(0, insertion) + JSONObject.quote(date) + ":" + replacement
                + separator + raw.substring(insertion);
    }

    private static int space(String raw, int at) {
        while (at < raw.length() && Character.isWhitespace(raw.charAt(at))) at++;
        return at;
    }

    private static int quotedEnd(String raw, int at) {
        if (raw.charAt(at++) != '"') throw new IllegalArgumentException();
        while (at < raw.length()) {
            char value = raw.charAt(at++);
            if (value == '"') return at;
            if (value == '\\') at++;
        }
        throw new IllegalArgumentException();
    }

    private static int valueEnd(String raw, int at) {
        if (raw.charAt(at) == '"') return quotedEnd(raw, at);
        if (raw.charAt(at) != '{' && raw.charAt(at) != '[') {
            int end = at;
            while (end < raw.length() && raw.charAt(end) != ',' && raw.charAt(end) != '}') end++;
            return end;
        }
        int depth = 0;
        for (int index = at; index < raw.length(); index++) {
            char value = raw.charAt(index);
            if (value == '"') {
                index = quotedEnd(raw, index) - 1;
                continue;
            }
            if (value == '{' || value == '[') depth++;
            if ((value == '}' || value == ']') && --depth == 0) return index + 1;
        }
        throw new IllegalArgumentException();
    }
}
