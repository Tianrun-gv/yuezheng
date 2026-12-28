package com.yuezheng.common;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/** 数据库里存成 JSON 的列，和 AI 服务来回的数据，都用它读写。 */
public final class Json {
    private static final JsonMapper MAPPER = JsonMapper.builder().build();

    private Json() {
    }

    public static JsonNode read(String s) {
        return s == null ? null : MAPPER.readTree(s);
    }

    public static String write(Object o) {
        return MAPPER.writeValueAsString(o);
    }

    public static JsonNode tree(Object o) {
        return MAPPER.valueToTree(o);
    }

    public static ObjectNode object() {
        return MAPPER.createObjectNode();
    }

    public static ArrayNode array() {
        return MAPPER.createArrayNode();
    }

    /** 没有这个字段或者是 null，都算空。 */
    public static boolean none(JsonNode n) {
        return n == null || n.isNull() || n.isMissingNode();
    }
}
