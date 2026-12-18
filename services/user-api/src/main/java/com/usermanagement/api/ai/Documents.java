package com.usermanagement.api.ai;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import software.amazon.awssdk.core.SdkNumber;
import software.amazon.awssdk.core.document.Document;

/**
 * Converts between plain Java JSON values (Map, List, String, Number, Boolean, null) and the AWS SDK's
 * {@link Document}, which Converse uses for tool input and JSON Schema. Only BedrockConverseAiClient needs this.
 */
final class Documents {

    private Documents() {
    }

    static Document toDocument(Object value) {
        if (value == null) {
            return Document.fromNull();
        }
        if (value instanceof String s) {
            return Document.fromString(s);
        }
        if (value instanceof Boolean b) {
            return Document.fromBoolean(b);
        }
        if (value instanceof Number n) {
            return numberToDocument(n);
        }
        if (value instanceof Map<?, ?> map) {
            Map<String, Document> members = new HashMap<>();
            map.forEach((key, member) -> members.put(String.valueOf(key), toDocument(member)));
            return Document.fromMap(members);
        }
        if (value instanceof List<?> list) {
            List<Document> items = new ArrayList<>();
            list.forEach(item -> items.add(toDocument(item)));
            return Document.fromList(items);
        }
        throw new IllegalArgumentException("Not a JSON value: " + value.getClass().getName());
    }

    private static Document numberToDocument(Number n) {
        if (n instanceof Integer i) {
            return Document.fromNumber(i);
        }
        if (n instanceof Long l) {
            return Document.fromNumber(l);
        }
        if (n instanceof BigDecimal d) {
            return Document.fromNumber(d);
        }
        if (n instanceof BigInteger i) {
            return Document.fromNumber(i);
        }
        return Document.fromNumber(n.doubleValue());
    }

    /** A JSON object from the model (tool input). Not an object (or null) → empty map. */
    static Map<String, Object> toMap(Document document) {
        if (document == null || !document.isMap()) {
            return Map.of();
        }
        Map<String, Object> result = new HashMap<>();
        document.asMap().forEach((key, member) -> result.put(key, toJava(member)));
        return result;
    }

    /** Whole numbers become Long, others Double: what a tool can rely on is "Number". */
    static Object toJava(Document document) {
        if (document == null || document.isNull()) {
            return null;
        }
        if (document.isString()) {
            return document.asString();
        }
        if (document.isBoolean()) {
            return document.asBoolean();
        }
        if (document.isNumber()) {
            return numberToJava(document.asNumber());
        }
        if (document.isMap()) {
            return toMap(document);
        }
        List<Object> items = new ArrayList<>();
        document.asList().forEach(item -> items.add(toJava(item)));
        return items;
    }

    private static Object numberToJava(SdkNumber number) {
        BigDecimal decimal = number.bigDecimalValue();
        try {
            return decimal.longValueExact();
        } catch (ArithmeticException notWhole) {
            return decimal.doubleValue();
        }
    }
}