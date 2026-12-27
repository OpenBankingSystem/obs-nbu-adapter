package ua.obs.nbu.application;

import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import org.springframework.stereotype.Service;
import tools.jackson.databind.JsonNode;
import ua.obs.nbu.domain.NbuProblem;
import ua.obs.nbu.domain.OfficialRate;

/** Official hryvnia rates in force on a day. */
@Service
public class OfficialRates {
    private static final LocalDate EARLIEST = LocalDate.of(1996, 9, 2);
    private static final DateTimeFormatter SOURCE_DATE = DateTimeFormatter.ofPattern("dd.MM.yyyy");
    private final NbuOpenData source;
    private final Clock clock;

    public OfficialRates(NbuOpenData source, Clock clock) { this.source = source; this.clock = clock; }

    /** Empty when the rates are not published yet: the next day's rates appear in the afternoon before. */
    public List<OfficialRate> on(LocalDate date) {
        if (date == null || date.isBefore(EARLIEST) || date.isAfter(LocalDate.now(clock.withZone(ZoneId.of("Europe/Kyiv"))).plusDays(10)))
            throw NbuProblem.invalid("INVALID_RATE_DATE");
        var rows = source.get("/NBUStatService/v1/statdirectory/exchange?date=" + date.format(DateTimeFormatter.BASIC_ISO_DATE) + "&json");
        if (!rows.isArray()) throw NbuProblem.rejected("UNEXPECTED_RATES_FORMAT");
        var rates = new ArrayList<OfficialRate>();
        var currencies = new HashSet<String>();
        for (JsonNode row : rows) {
            // Never pass off another day's rate as the requested one.
            if (!date.format(SOURCE_DATE).equals(row.path("exchangedate").asString(""))) throw NbuProblem.rejected("RATE_DATE_MISMATCH");
            if (!row.path("rate").isNumber() || !row.path("r030").isIntegralNumber()) throw NbuProblem.rejected("INVALID_RATE");
            var rate = new OfficialRate(row.path("cc").asString(""), "%03d".formatted(row.path("r030").asInt()),
                    row.path("txt").asString("").strip(), row.path("rate").decimalValue());
            if (!currencies.add(rate.currency())) throw NbuProblem.rejected("DUPLICATE_RATE");
            rates.add(rate);
        }
        return List.copyOf(rates);
    }
}
