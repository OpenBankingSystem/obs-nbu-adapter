package ua.obs.nbu.domain;

import java.util.HashSet;
import java.util.List;

/** Current state of a directory. Entry codes are unique: consumers use them as keys. */
public record Directory(String code, List<String> keyFields, List<DirectoryEntry> entries) {
    public Directory {
        keyFields = List.copyOf(keyFields);
        entries = List.copyOf(entries);
        var codes = new HashSet<String>();
        for (var entry : entries) {
            if (entry.code() == null || entry.code().isBlank() || entry.code().length() > 200 || entry.name() == null)
                throw NbuProblem.rejected("INVALID_DIRECTORY_ENTRY");
            if (!codes.add(entry.code())) throw NbuProblem.rejected("DUPLICATE_DIRECTORY_CODE");
        }
    }
}
