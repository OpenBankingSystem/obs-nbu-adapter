package ua.obs.nbu.application;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.TreeMap;
import java.util.TreeSet;
import org.springframework.stereotype.Service;
import tools.jackson.databind.JsonNode;
import ua.obs.nbu.domain.Directory;
import ua.obs.nbu.domain.DirectoryEntry;
import ua.obs.nbu.domain.DirectoryInfo;
import ua.obs.nbu.domain.NbuProblem;

/** Directories the National Bank publishes for statistical reporting, and the bank registry in the same shape. */
@Service
public class Directories {
    private static final String ROOT = "/NBUStatService/v1/statdirectory/stat/dim";
    private static final String NAME = "TXT";
    private final NbuOpenData source;
    private final BankRegistry banks;

    public Directories(NbuOpenData source, BankRegistry banks) { this.source = source; this.banks = banks; }

    public List<DirectoryInfo> list() {
        var rows = source.get(ROOT);
        if (!rows.isArray() || rows.isEmpty()) throw NbuProblem.rejected("UNEXPECTED_DIRECTORY_LIST");
        var result = new ArrayList<DirectoryInfo>();
        result.add(new DirectoryInfo(BankRegistry.BANKS, "Банки України", null));
        result.add(new DirectoryInfo(BankRegistry.BRANCHES, "Відокремлені підрозділи банків України", null));
        for (JsonNode row : rows) {
            var code = row.path("typeMnemonic").asString("");
            if (!valid(code)) throw NbuProblem.rejected("INVALID_DIRECTORY_CODE");
            var revision = row.path("lastModify").asString("");
            result.add(new DirectoryInfo(code, row.path("typeName").asString(code).strip(), revision.isBlank() ? null : revision));
        }
        return List.copyOf(result);
    }

    public Directory get(String code) {
        if (code == null || !valid(code)) throw NbuProblem.invalid("INVALID_DIRECTORY_CODE");
        if (BankRegistry.BANKS.equals(code)) return banks.banks();
        if (BankRegistry.BRANCHES.equals(code)) return banks.branches();
        var rows = source.get(ROOT + "/" + code);
        if (!rows.isArray()) throw NbuProblem.rejected("UNEXPECTED_DIRECTORY_FORMAT");
        var records = new ArrayList<TreeMap<String, String>>();
        for (JsonNode row : rows) {
            var fields = new TreeMap<String, String>();
            for (var field : row.properties()) {
                var value = field.getValue();
                if (value.isContainer()) throw NbuProblem.rejected("UNEXPECTED_DIRECTORY_FORMAT");
                var text = value.isNull() ? "" : value.asString().strip();
                if (!text.isEmpty()) fields.put(field.getKey().toUpperCase(Locale.ROOT), text);
            }
            // The source contains stray rows without any code; nothing can refer to them.
            if (fields.keySet().stream().anyMatch(field -> !field.startsWith(NAME))) records.add(fields);
        }
        var key = key(code, records);
        return new Directory(code, key, records.stream().map(fields -> entry(key, fields)).toList());
    }

    /**
     * A directory is normally keyed by the field it is named after: kl_r040 by R040, kod_f027 by F027. A few describe
     * combinations instead; those are keyed by all their coded fields.
     */
    private static List<String> key(String code, List<TreeMap<String, String>> records) {
        var own = switch (code) {
            case "spr_kodter" -> "KU";
            case "r020_kl" -> "KL";
            default -> code.replaceFirst("^(kl|kod)_", "").toUpperCase(Locale.ROOT);
        };
        if (unique(List.of(own), records)) return List.of(own);
        var fields = new TreeSet<String>();
        records.forEach(record -> fields.addAll(record.keySet()));
        fields.removeIf(field -> field.startsWith(NAME));
        if (fields.isEmpty() || !unique(List.copyOf(fields), records)) throw NbuProblem.rejected("AMBIGUOUS_DIRECTORY_KEY");
        return List.copyOf(fields);
    }

    private static boolean unique(List<String> key, List<TreeMap<String, String>> records) {
        var seen = new HashSet<String>();
        for (var record : records) {
            if (key.size() == 1 && !record.containsKey(key.getFirst())) return false;
            if (!seen.add(code(key, record))) return false;
        }
        return true;
    }

    private static String code(List<String> key, TreeMap<String, String> record) {
        return String.join(":", key.stream().map(field -> record.getOrDefault(field, "")).toList());
    }

    private static DirectoryEntry entry(List<String> key, TreeMap<String, String> fields) {
        var attributes = new TreeMap<>(fields);
        var name = attributes.remove(NAME);
        if (key.size() == 1) attributes.remove(key.getFirst());
        return new DirectoryEntry(code(key, fields), name == null ? "" : name, attributes);
    }

    private static boolean valid(String code) { return code.matches("[a-z0-9_]{2,40}"); }
}
