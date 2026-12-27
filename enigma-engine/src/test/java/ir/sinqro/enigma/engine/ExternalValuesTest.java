package ir.sinqro.enigma.engine;

import ir.sinqro.enigma.exception.QueryRuleException;
import ir.sinqro.enigma.external.ExternalAttribute;
import ir.sinqro.enigma.model.FilterPredicate;
import ir.sinqro.enigma.model.SortDirection;
import ir.sinqro.enigma.query.Filters;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assertions.assertTimeout;

/** Conditions and orders on values that are not in the database. */
class ExternalValuesTest {

    enum Level {LOW, MID, HIGH}

    private static final ValueConverter CONVERTER = new ValueConverter(ConversionStrategy.NONE, ZoneOffset.UTC, 3);
    /** Entities 1 to 4; the last one has no value. */
    private static final List<Integer> ALL = List.of(1, 2, 3, 4);

    private static final ExternalAttribute<Level> LEVEL =
            ExternalAttribute.of("level", Level.class, () -> Map.of(1, Level.LOW, 2, Level.MID, 3, Level.HIGH));
    private static final ExternalAttribute<String> TEXT =
            ExternalAttribute.of("text", String.class, () -> Map.of(1, "Ab%c", 2, "abc", 3, "x_y\\z"));

    /** The entities that a query would return. */
    private static List<Integer> matching(ExternalAttribute<?> attribute, FilterPredicate filter) {
        ExternalValues.Match match = new ExternalValues(attribute)
                .match(filter.field(), filter.operator(), filter.value(), CONVERTER);
        return ALL.stream().filter(id -> match.keys().contains(id) != match.except()).toList();
    }

    @Test
    void comparesValues() {
        assertThat(matching(LEVEL, Filters.eq("level", "mid"))).containsExactly(2);
        assertThat(matching(LEVEL, Filters.neq("level", "MID"))).containsExactly(1, 3, 4);
        assertThat(matching(LEVEL, Filters.in("level", "LOW", "HIGH"))).containsExactly(1, 3);
        assertThat(matching(LEVEL, Filters.notIn("level", "LOW", "HIGH"))).containsExactly(2, 4);
        assertThat(matching(LEVEL, Filters.gt("level", "LOW"))).containsExactly(2, 3);
        assertThat(matching(LEVEL, Filters.gte("level", "MID"))).containsExactly(2, 3);
        assertThat(matching(LEVEL, Filters.lt("level", "HIGH"))).containsExactly(1, 2);
        assertThat(matching(LEVEL, Filters.lte("level", "LOW"))).containsExactly(1);
        assertThat(matching(LEVEL, Filters.between("level", "MID", null))).containsExactly(2, 3);
        assertThat(matching(LEVEL, Filters.between("level", null, "MID"))).containsExactly(1, 2);
        assertThat(matching(LEVEL, Filters.between("level", "MID", "MID"))).containsExactly(2);
        assertThat(matching(LEVEL, Filters.isNull("level"))).containsExactly(4);
        assertThat(matching(LEVEL, Filters.isNotNull("level"))).containsExactly(1, 2, 3);
    }

    @Test
    void theDefaultCountsAsAValue() {
        ExternalAttribute<Level> level = LEVEL.otherwise(Level.LOW);
        assertThat(matching(level, Filters.eq("level", "LOW"))).containsExactly(1, 4);
        assertThat(matching(level, Filters.neq("level", "LOW"))).containsExactly(2, 3);
        assertThat(matching(level, Filters.isNull("level"))).isEmpty();
        assertThat(matching(level, Filters.isNotNull("level"))).containsExactlyElementsOf(ALL);
    }

    @Test
    void comparesTextLikeTheDatabase() {
        assertThat(matching(TEXT, Filters.contains("text", "B%"))).containsExactly(1);
        assertThat(matching(TEXT, Filters.notContains("text", "b"))).containsExactly(3, 4);
        assertThat(matching(TEXT, Filters.startsWith("text", "AB"))).containsExactly(1, 2);
        assertThat(matching(TEXT, Filters.endsWith("text", "\\Z"))).containsExactly(3);
        assertThat(matching(TEXT, Filters.like("text", "a%C"))).containsExactly(1, 2);
        assertThat(matching(TEXT, Filters.like("text", "a_c"))).containsExactly(2);
        assertThat(matching(TEXT, Filters.like("text", "%\\%_"))).containsExactly(1);
        assertThat(matching(TEXT, Filters.like("text", "x\\_y%"))).containsExactly(3);
        assertThat(matching(TEXT, Filters.like("text", "%y\\\\z"))).containsExactly(3);
        assertThat(matching(TEXT, Filters.like("text", "%"))).containsExactly(1, 2, 3);
        assertThat(matching(TEXT, Filters.like("text", ""))).isEmpty();
        assertThat(matching(TEXT, Filters.notLike("text", "a%"))).containsExactly(3, 4);
    }

    @Test
    void patternsOfClientsCannotTakeForever() {
        ExternalAttribute<String> text = ExternalAttribute.of("text", String.class, () -> Map.of(1, "a".repeat(5_000)));
        assertTimeout(Duration.ofSeconds(2), () ->
                assertThat(matching(text, Filters.like("text", "%a".repeat(400) + "b"))).isEmpty());
    }

    @Test
    void numbersAreEqualWhateverTheirScale() {
        ExternalAttribute<BigDecimal> price = ExternalAttribute.of("price", BigDecimal.class,
                () -> Map.of(1, new BigDecimal("1.0"), 2, new BigDecimal("1.00"), 3, BigDecimal.TEN));
        assertThat(matching(price, Filters.eq("price", 1))).containsExactly(1, 2);
        assertThat(new ExternalValues(price).ranking(SortDirection.ASC).keys().get(0)).containsExactlyInAnyOrder(1, 2);
    }

    @Test
    void impossibleConditionsAreErrorsOfTheClient() {
        assertThatThrownBy(() -> matching(LEVEL, Filters.eq("level", "none"))).isInstanceOf(QueryRuleException.class)
                .hasMessageContaining("level");
        assertThatThrownBy(() -> matching(LEVEL, Filters.like("level", "L%"))).isInstanceOf(QueryRuleException.class);
        assertThatThrownBy(() -> matching(LEVEL, Filters.in("level", "LOW", "MID", "HIGH", "LOW")))
                .isInstanceOf(QueryRuleException.class).hasMessageContaining("size of 3");
        ExternalAttribute<Object> unordered = ExternalAttribute.of("o", Object.class, () -> Map.of(1, "x"));
        assertThatThrownBy(() -> matching(unordered, Filters.gt("o", "x"))).isInstanceOf(QueryRuleException.class);
        assertThatThrownBy(() -> new ExternalValues(unordered).ranking(SortDirection.ASC))
                .isInstanceOf(QueryRuleException.class).hasMessageContaining("have no order");
    }

    /** Ids by position; those that are not mentioned share the last list. */
    private static List<List<Integer>> order(ExternalAttribute<?> attribute, SortDirection direction) {
        ExternalValues.Ranking ranking = new ExternalValues(attribute).ranking(direction);
        TreeSet<Integer> positions = new TreeSet<>(ranking.keys().keySet());
        positions.add(ranking.others());
        return positions.stream().map(position -> ALL.stream().filter(id -> position == ranking.keys().entrySet()
                .stream().filter(e -> e.getValue().contains(id)).findFirst().map(Map.Entry::getKey)
                .orElse(ranking.others())).toList()).toList();
    }

    @Test
    void ranksValuesAndPutsMissingOnesLast() {
        assertThat(order(LEVEL, SortDirection.ASC)).containsExactly(List.of(1), List.of(2), List.of(3), List.of(4));
        assertThat(order(LEVEL, SortDirection.DESC)).containsExactly(List.of(3), List.of(2), List.of(1), List.of(4));
        assertThat(order(LEVEL.otherwise(Level.MID), SortDirection.ASC))
                .containsExactly(List.of(1), List.of(2, 4), List.of(3));
        assertThat(order(LEVEL.priority(Level.MID), SortDirection.ASC))
                .containsExactly(List.of(2), List.of(1, 3), List.of(4));
    }

    @Test
    void ordersNothingIfAllAreEqual() {
        assertThat(new ExternalValues(ExternalAttribute.flag("f", List::of)).ranking(SortDirection.DESC).isTrivial())
                .isTrue();
        assertThat(new ExternalValues(LEVEL.otherwise(Level.LOW).orderedBy((a, b) -> 0)).ranking(SortDirection.ASC)
                .isTrivial()).isTrue();
    }
}
