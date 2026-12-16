package com.dji.common.dto.xianyu.seller;

import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.core.JsonToken;
import com.fasterxml.jackson.databind.DeserializationContext;
import com.fasterxml.jackson.databind.JsonDeserializer;
import com.fasterxml.jackson.databind.JsonNode;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Iterator;
import java.util.List;

/**
 * 兼容闲鱼卖家订单商品规格行的反序列化器。
 * 历史/常规格式为字符串数组：["DJI Pocket 4 Pro", "含256G卡"]
 * 新版格式为对象数组：[{"key":"型号","value":"DJI Pocket 4 Pro"}, {"key":"配件","value":"含256G卡"}]
 * 或包含 name/text 等展示字段的对象。
 */
public class ItemInfoLinesDeserializer extends JsonDeserializer<List<String>> {

    @Override
    public List<String> deserialize(JsonParser p, DeserializationContext ctxt) throws IOException {
        JsonToken token = p.currentToken();
        if (token == JsonToken.VALUE_NULL) {
            return Collections.emptyList();
        }
        if (token != JsonToken.START_ARRAY) {
            String val = extractSingleValue(p.readValueAsTree());
            if (val != null && !val.trim().isEmpty()) {
                List<String> single = new ArrayList<>();
                single.add(val.trim());
                return single;
            }
            return Collections.emptyList();
        }

        List<String> result = new ArrayList<>();
        JsonNode arrayNode = p.readValueAsTree();
        if (arrayNode == null || !arrayNode.isArray()) {
            return Collections.emptyList();
        }

        for (JsonNode element : arrayNode) {
            String val = extractSingleValue(element);
            if (val != null && !val.trim().isEmpty()) {
                result.add(val.trim());
            }
        }
        return result;
    }

    private String extractSingleValue(JsonNode node) {
        if (node == null || node.isNull()) {
            return null;
        }
        if (node.isValueNode()) {
            return node.asText();
        }
        if (node.isObject()) {
            if (node.hasNonNull("value")) {
                JsonNode vNode = node.get("value");
                if (vNode.isValueNode()) {
                    return vNode.asText();
                }
            }
            if (node.hasNonNull("text")) {
                JsonNode tNode = node.get("text");
                if (tNode.isValueNode()) {
                    return tNode.asText();
                }
            }
            if (node.hasNonNull("name")) {
                JsonNode nNode = node.get("name");
                if (nNode.isValueNode()) {
                    return nNode.asText();
                }
            }
            Iterator<String> fieldNames = node.fieldNames();
            StringBuilder sb = new StringBuilder();
            while (fieldNames.hasNext()) {
                String fn = fieldNames.next();
                JsonNode val = node.get(fn);
                if (val != null && val.isValueNode() && !val.asText().trim().isEmpty()) {
                    if (sb.length() > 0) sb.append(" ");
                    sb.append(val.asText().trim());
                }
            }
            if (sb.length() > 0) {
                return sb.toString();
            }
        }
        return null;
    }
}
