package ua.obs.nbu.domain;

import java.math.BigDecimal;

public record OfficialRate(String currency, String numericCode, String name, BigDecimal uahPerUnit) {
    public OfficialRate {
        if (currency == null || !currency.matches("[A-Z]{3}") || numericCode == null || !numericCode.matches("[0-9]{3}")
                || name == null || name.isBlank() || uahPerUnit == null || uahPerUnit.signum() <= 0) throw NbuProblem.rejected("INVALID_RATE");
    }
}
