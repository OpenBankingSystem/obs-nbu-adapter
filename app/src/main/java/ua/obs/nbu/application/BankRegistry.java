package ua.obs.nbu.application;

import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import org.springframework.stereotype.Service;
import tools.jackson.databind.JsonNode;
import ua.obs.nbu.domain.Directory;
import ua.obs.nbu.domain.DirectoryEntry;
import ua.obs.nbu.domain.NbuProblem;

/** State register of banks. Banks in liquidation stay listed so that old documents can still be explained. */
@Service
public class BankRegistry {
    public static final String BANKS = "banks";
    public static final String BRANCHES = "bank_branches";
    private static final DateTimeFormatter SOURCE_DATE = DateTimeFormatter.ofPattern("dd.MM.yyyy");
    private final NbuOpenData source;

    public BankRegistry(NbuOpenData source) { this.source = source; }

    /** Keyed by the six-digit bank code. ACTIVE is true only for banks in the National Bank's list of operating ones. */
    public Directory banks() {
        var operating = new HashMap<String, JsonNode>();
        for (JsonNode bank : rows("/NBU_BankInfo/get_data_branch_glbank?json")) operating.put(bankCode(bank, "GLMFO"), bank);
        var entries = new TreeMap<String, DirectoryEntry>();
        for (JsonNode unit : rows("/NBU_BankInfo/get_data_branch?json"))
            if (unit.path("TYP").asInt(-1) == 0) {
                var code = bankCode(unit, "GLMFO");
                if (entries.put(code, bank(code, unit, operating.get(code))) != null) throw NbuProblem.rejected("DUPLICATE_BANK");
            }
        operating.forEach((code, bank) -> entries.computeIfAbsent(code, missing -> bank(missing, bank, bank)));
        return new Directory(BANKS, List.of("GLMFO"), List.copyOf(entries.values()));
    }

    /** Keyed by the National Bank's unit identifier. */
    public Directory branches() {
        var entries = new ArrayList<DirectoryEntry>();
        for (JsonNode unit : rows("/NBU_BankInfo/get_data_branch?json")) {
            if (unit.path("TYP").asInt(-1) == 0) continue;
            var attributes = common(unit);
            put(attributes, "BANK_CODE", bankCode(unit, "GLMFO"));
            put(attributes, "UNIT_BANK_CODE", bankCode(unit, "MFO"));
            put(attributes, "BANK_NAME", text(unit, "N_GOL"));
            put(attributes, "TYPE_CODE", text(unit, "TYP"));
            attributes.put("ACTIVE", Boolean.toString(unit.path("KSTAN").asInt() == 1 && unit.path("STAN_GOL").asInt() == 1));
            entries.add(new DirectoryEntry(text(unit, "IDNBU"), name(unit), attributes));
        }
        return new Directory(BRANCHES, List.of("IDNBU"), entries);
    }

    private static DirectoryEntry bank(String code, JsonNode unit, JsonNode operating) {
        var attributes = common(unit);
        put(attributes, "FULL_NAME", text(unit, "FULLNAME"));
        put(attributes, "NAME_EN", text(operating == null ? unit : operating, operating == null ? "NAME_E" : "SHORTNAME_EN"));
        put(attributes, "EDRPOU", text(unit, "KOD_EDRPOU"));
        attributes.put("ACTIVE", Boolean.toString(operating != null));
        attributes.put("TYPE", "BANK");
        if (operating != null) {
            put(attributes, "LICENSE", text(operating, "N_PR_LIC"));
            put(attributes, "LICENSE_NUMBER", text(operating, "NUM_LIC"));
            put(attributes, "WEBSITE", text(operating, "WEBSITE"));
        }
        return new DirectoryEntry(code, name(unit), attributes);
    }

    private static Map<String, String> common(JsonNode unit) {
        var attributes = new HashMap<String, String>();
        put(attributes, "NBU_ID", text(unit, "IDNBU"));
        put(attributes, "STATUS", text(unit, "N_STAN"));
        put(attributes, "REGION", text(unit, "N_OBL"));
        put(attributes, "CITY", text(unit, "NP"));
        put(attributes, "ADDRESS", text(unit, "ADRESS"));
        put(attributes, "POSTAL_CODE", text(unit, "P_IND"));
        put(attributes, "PHONE", text(unit, "TELEFON"));
        put(attributes, "OPENED", date(unit, "D_OPEN"));
        put(attributes, "CLOSED", date(unit, "D_CLOSE"));
        return attributes;
    }

    private JsonNode rows(String path) {
        var rows = source.get(path);
        // An empty register would make every bank unknown.
        if (!rows.isArray() || rows.isEmpty()) throw NbuProblem.rejected("UNEXPECTED_BANK_REGISTRY");
        return rows;
    }

    private static String bankCode(JsonNode unit, String field) {
        var code = text(unit, field);
        if (code == null || !code.matches("[0-9]{6}")) throw NbuProblem.rejected("INVALID_BANK_CODE");
        return code;
    }

    private static String name(JsonNode unit) {
        var name = text(unit, "SHORTNAME");
        return name != null ? name : text(unit, "FULLNAME");
    }

    private static String text(JsonNode unit, String field) {
        var value = unit.path(field);
        if (value.isMissingNode() || value.isNull()) return null;
        var text = value.asString("").strip();
        return text.isEmpty() ? null : text;
    }

    private static String date(JsonNode unit, String field) {
        var value = text(unit, field);
        if (value == null) return null;
        try { return LocalDate.parse(value, SOURCE_DATE).toString(); }
        catch (DateTimeParseException malformed) { return null; }
    }

    private static void put(Map<String, String> attributes, String name, String value) { if (value != null) attributes.put(name, value); }
}
