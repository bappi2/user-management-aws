package com.usermanagement.api.ai;

import java.util.HashMap;
import java.util.Map;

/** Helper for JSON-like maps from the model or our tool definitions. */
final class JsonMaps {

    private JsonMaps() {
    }

    /**
     * The entries without null keys/values (null map → empty). Callers wrap it in Map.copyOf, which rejects nulls:
     * model JSON can contain {"filter": null}, and for tool input "null" and "missing" mean the same.
     * (Map.copyOf stays in the record constructors themselves: SpotBugs only sees it there.)
     */
    static Map<String, Object> withoutNulls(Map<String, Object> map) {
        Map<String, Object> result = new HashMap<>();
        if (map != null) {
            map.forEach((key, value) -> {
                if (key != null && value != null) {
                    result.put(key, value);
                }
            });
        }
        return result;
    }
}