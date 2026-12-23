package com.eagle.openapi.contract;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * OpenAPI 契约快照规范化器。
 *
 * <p>将 OpenAPI JSON 递归按键名字典序排序，并对无语义顺序的集合字段（如 {@code required}、
 * {@code tags} 声明列表）做确定性排序，确保跨 JVM、跨操作系统的离线快照与 Git Diff 100% 稳定。
 *
 * @author eagle
 */
public final class OpenApiContractNormalizer {

    private static final ObjectMapper MAPPER = JsonMapper.builder().findAndAddModules().build();

    private OpenApiContractNormalizer() {
    }

    /**
     * 将原始 OpenAPI JSON 字符串规范化为确定性格式（带尾部换行）。
     *
     * @param rawJson 原始 OpenAPI JSON
     * @return 规范化后的美观 JSON 字符串
     */
    public static String normalize(String rawJson) {
        JsonNode root = MAPPER.readTree(rawJson);
        JsonNode normalized = normalizeNode(root, null);
        return MAPPER.writerWithDefaultPrettyPrinter().writeValueAsString(normalized) + "\n";
    }

    private static JsonNode normalizeNode(JsonNode node, @org.jspecify.annotations.Nullable String fieldName) {
        if (node instanceof ObjectNode objectNode) {
            Map<String, JsonNode> sorted = new TreeMap<>();
            for (var entry : objectNode.properties()) {
                sorted.put(entry.getKey(), normalizeNode(entry.getValue(), entry.getKey()));
            }
            ObjectNode result = MAPPER.createObjectNode();
            for (var entry : sorted.entrySet()) {
                result.set(entry.getKey(), entry.getValue());
            }
            return result;
        }
        if (node instanceof ArrayNode arrayNode) {
            List<JsonNode> items = new ArrayList<>(arrayNode.size());
            for (JsonNode element : arrayNode) {
                items.add(normalizeNode(element, null));
            }
            if ("required".equals(fieldName) && items.stream().allMatch(JsonNode::isString)) {
                items.sort(Comparator.comparing(JsonNode::asString));
            } else if ("type".equals(fieldName) && items.stream().allMatch(JsonNode::isString)) {
                items.sort(Comparator.comparingInt((JsonNode n) -> "null".equals(n.asString()) ? 1 : 0)
                        .thenComparing(n -> n.asString()));
            } else if ("tags".equals(fieldName) && items.stream().allMatch(n -> n.isObject() && n.has("name"))) {
                items.sort(Comparator.comparing(n -> n.get("name").asString()));
            } else if ("x-eagle-errors".equals(fieldName)
                    && items.stream().allMatch(n -> n.isObject() && n.has("code"))) {
                items.sort(Comparator.comparingInt((JsonNode n) -> n.get("code").asInt())
                        .thenComparing(n -> n.has("status") ? n.get("status").asString() : ""));
            }
            ArrayNode result = MAPPER.createArrayNode();
            for (JsonNode item : items) {
                result.add(item);
            }
            return result;
        }
        return node;
    }
}
