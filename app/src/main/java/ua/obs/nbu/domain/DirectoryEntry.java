package ua.obs.nbu.domain;

import java.util.Collections;
import java.util.Map;
import java.util.TreeMap;

public record DirectoryEntry(String code, String name, Map<String, String> attributes) {
    public DirectoryEntry { attributes = Collections.unmodifiableMap(new TreeMap<>(attributes)); }
}
