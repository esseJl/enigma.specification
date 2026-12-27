package ir.sinqro.enigma.engine;

import ir.sinqro.enigma.model.ComparisonOperator;
import ir.sinqro.enigma.model.MultiValue;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

class ValueConverterTest {

    enum Mixed {active, ACTIVE, Title}

    private final ValueConverter converter = new ValueConverter(ConversionStrategy.NONE, ZoneId.of("Asia/Tehran"), 3);

    private void rejects(Object value, Class<?> type) {
        assertThatIllegalArgumentException().isThrownBy(() -> converter.convertValue(value, type));
    }

    @Test
    void numbers() {
        assertThat(converter.convertValue("42", long.class)).isEqualTo(42L);
        assertThat(converter.convertValue(42, Long.class)).isEqualTo(42L);
        assertThat(converter.convertValue(5.0, Integer.class)).isEqualTo(5);
        assertThat(converter.convertValue("7", Byte.class)).isEqualTo((byte) 7);
        assertThat(converter.convertValue("1.50", BigDecimal.class)).isEqualTo(new BigDecimal("1.50"));
        assertThat(converter.convertValue("12", BigInteger.class)).isEqualTo(BigInteger.valueOf(12));
        rejects("5.5", Integer.class);
        rejects("3000000000", Integer.class);
        rejects("", Integer.class);
        rejects("abc", Double.class);
    }

    @Test
    void hugeExponentsAreRejectedInsteadOfExpanded() {
        rejects("1e999999999", BigDecimal.class);
        rejects("1e999999999", BigInteger.class);
        rejects("1e-999999999", Long.class);
        rejects("9".repeat(5_000), BigInteger.class);
    }

    @Test
    void datesAndTimes() {
        assertThat(converter.convertValue("2024/02/29", LocalDate.class)).isEqualTo(LocalDate.of(2024, 2, 29));
        assertThat(converter.convertValue("2024-02-29T10:15:30", LocalDate.class)).isEqualTo(LocalDate.of(2024, 2, 29));
        LocalDateTime morning = LocalDateTime.of(2024, 1, 2, 3, 4);
        for (String text : List.of("2024-01-02T03:04", "2024-01-02 03:04:00", "2024/01/02 03:04", "2024/01/02T03:04:00.000")) {
            assertThat(converter.convertValue(text, LocalDateTime.class)).as(text).isEqualTo(morning);
        }
        assertThat(converter.convertValue("2024-01-02", LocalDateTime.class)).isEqualTo(LocalDate.of(2024, 1, 2).atStartOfDay());
        assertThat(converter.convertValue("2024-01-02T03:04", Instant.class)).isEqualTo(Instant.parse("2024-01-01T23:34:00Z"));
        assertThat(converter.convertValue("2024-01-02T03:04:00Z", LocalDateTime.class)).isEqualTo(LocalDateTime.of(2024, 1, 2, 6, 34));
        assertThat(converter.convertValue("2024-01-02T03:04:00+01:00", OffsetDateTime.class))
                .isEqualTo(OffsetDateTime.parse("2024-01-02T03:04:00+01:00"));
        assertThat(converter.convertValue("03:04", LocalTime.class)).isEqualTo(LocalTime.of(3, 4));
    }

    @Test
    void impossibleDatesAreRejectedInsteadOfAdjusted() {
        rejects("2024-02-30", LocalDate.class);
        rejects("2023/02/29", LocalDate.class);
        rejects("2023-02-29 10:00", LocalDateTime.class);
    }

    @Test
    void enumsPreferTheExactName() {
        assertThat(converter.convertValue("active", Mixed.class)).isEqualTo(Mixed.active);
        assertThat(converter.convertValue("ACTIVE", Mixed.class)).isEqualTo(Mixed.ACTIVE);
        assertThat(converter.convertValue("TITLE", Mixed.class)).isEqualTo(Mixed.Title);
        rejects("other", Mixed.class);
    }

    @Test
    void otherTypes() {
        UUID id = UUID.randomUUID();
        assertThat(converter.convertValue(id.toString(), UUID.class)).isEqualTo(id);
        assertThat(converter.convertValue("yes", boolean.class)).isEqualTo(true);
        assertThat(converter.convertValue(0, Boolean.class)).isEqualTo(false);
        assertThat(converter.convertValue("x", char.class)).isEqualTo('x');
        assertThat(converter.convertValue(Mixed.Title, String.class)).isEqualTo("Title");
        rejects("maybe", Boolean.class);
        rejects("xy", Character.class);
        rejects("x", Thread.class);
    }

    @Test
    void inListsAreBounded() {
        assertThat(converter.convertMulti(new MultiValue(List.of("1", 2)), Long.class)).isEqualTo(List.of(1L, 2L));
        assertThatIllegalArgumentException().isThrownBy(
                () -> converter.convertMulti(new MultiValue(List.of(1, 2, 3, 4)), Long.class));
    }

    @Test
    void operatorsDoNotDependOnTheDefaultLocale() {
        Locale before = Locale.getDefault();
        try {
            Locale.setDefault(Locale.forLanguageTag("tr"));
            assertThat(ComparisonOperator.from("in")).isEqualTo(ComparisonOperator.IN);
        } finally {
            Locale.setDefault(before);
        }
    }

    @Test
    void userPatternsEscapeStrayBackslashes() {
        assertThat(ComparisonBuilder.userPattern("a%b_c")).isEqualTo("a%b_c");
        assertThat(ComparisonBuilder.userPattern("50\\%")).isEqualTo("50\\%");
        assertThat(ComparisonBuilder.userPattern("c:\\dir\\")).isEqualTo("c:\\\\dir\\\\");
    }
}
