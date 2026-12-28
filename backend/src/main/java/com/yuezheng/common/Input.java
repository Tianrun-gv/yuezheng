package com.yuezheng.common;

import tools.jackson.databind.JsonNode;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

/** 读请求里的字段，不合格就说清楚哪里不对。 */
public final class Input {
    private Input() {
    }

    public static String text(JsonNode body, String key, int limit, String name, boolean need) {
        JsonNode v = body.get(key);
        if (!Json.none(v) && !v.isString()) throw ApiException.bad(name + "要写成文字");
        String s = Json.none(v) ? "" : v.asString().replace("\r\n", "\n").strip();
        if (need && s.isEmpty()) throw ApiException.bad("还没有填" + name);
        if (s.length() > limit) throw ApiException.bad(name + "超过 " + limit + " 字");
        return s;
    }

    public static String text(JsonNode body, String key, int limit, String name) {
        return text(body, key, limit, name, false);
    }

    public static int integer(JsonNode body, String key, int low, int high, String name) {
        JsonNode v = body.get(key);
        if (Json.none(v) || !v.isInt() || v.asInt() < low || v.asInt() > high)
            throw ApiException.bad(name + "要在 " + low + " 到 " + high + " 之间");
        return v.asInt();
    }

    public static long id(JsonNode body, String key, String name) {
        JsonNode v = body.get(key);
        if (Json.none(v) || !v.isIntegralNumber()) throw ApiException.bad("请选" + name);
        return v.asLong();
    }

    public static boolean flag(JsonNode body, String key) {
        JsonNode v = body.get(key);
        return !Json.none(v) && v.isBoolean() && v.asBoolean();
    }

    public static String pick(List<String> options, JsonNode body, String key, String name) {
        JsonNode v = body.get(key);
        if (Json.none(v) || !v.isString() || !options.contains(v.asString())) throw ApiException.bad("请选" + name);
        return v.asString();
    }

    public static List<String> lines(JsonNode body, String key, String name) {
        List<String> out = new ArrayList<>();
        JsonNode v = body.get(key);
        if (Json.none(v)) return out;
        if (!v.isArray() || v.size() > 12) throw ApiException.bad(name + "最多 12 条");
        for (JsonNode x : v) {
            if (!x.isString() || x.asString().length() > 200) throw ApiException.bad(name + "每条 200 字以内");
            if (!x.asString().isBlank()) out.add(x.asString().strip());
        }
        return out;
    }

    private static final String[][] PERSONAL = {
            {"手机号", "(?<!\\d)1[3-9]\\d{9}(?!\\d)"}, {"身份证号", "(?<!\\d)\\d{17}[\\dXx](?!\\d)"}, {"姓名或学号", "(姓名|学号)\\s*[:：]"}};

    /** 作文里像个人信息的内容。 */
    public static List<String> personal(String text) {
        List<String> found = new ArrayList<>();
        for (String[] p : PERSONAL) if (Pattern.compile(p[1]).matcher(text).find()) found.add(p[0]);
        return found;
    }
}
