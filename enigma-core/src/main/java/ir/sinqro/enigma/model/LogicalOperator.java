package ir.sinqro.enigma.model;

import com.fasterxml.jackson.annotation.JsonCreator;

import java.util.Locale;

public enum LogicalOperator {
    AND,
    OR,
    NOT;

    @JsonCreator
    public static LogicalOperator from(String value) {
        if (value == null)
            return AND;
        return LogicalOperator.valueOf(value.trim().toUpperCase(Locale.ROOT));
    }
}
