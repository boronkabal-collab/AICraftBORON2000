package com.watermelon0117.aicraft.abilities;

import java.util.*;

/** Server-only handoff from naming to implementation; clients cannot replace the brief. */
public final class ItemConcepts {
    private static final Map<String,String> briefs = new LinkedHashMap<>();
    public static synchronized void remember(String id, String brief) {
        briefs.put(id, brief);
        while (briefs.size() > 1024) briefs.remove(briefs.keySet().iterator().next());
    }
    public static synchronized String get(String id) { return briefs.getOrDefault(id, ""); }
}
