package ir.sinqro.enigma.autoconfigure;

import ir.sinqro.enigma.grouping.HierarchyNode;
import ir.sinqro.enigma.model.ComparisonOperator;
import ir.sinqro.enigma.model.FilterGroup;
import ir.sinqro.enigma.model.FilterNode;
import ir.sinqro.enigma.model.FilterPredicate;
import ir.sinqro.enigma.model.FilterValue;
import ir.sinqro.enigma.model.LogicalOperator;
import ir.sinqro.enigma.model.MultiValue;
import ir.sinqro.enigma.model.PageRequest;
import ir.sinqro.enigma.model.PageResponse;
import ir.sinqro.enigma.model.QueryRequest;
import ir.sinqro.enigma.model.RangeValue;
import ir.sinqro.enigma.model.SingleValue;
import ir.sinqro.enigma.model.SortDirection;
import ir.sinqro.enigma.model.SortRequest;
import org.springframework.aot.hint.BindingReflectionHintsRegistrar;
import org.springframework.aot.hint.RuntimeHints;
import org.springframework.aot.hint.RuntimeHintsRegistrar;

/**
 * Lets Jackson read requests and write responses in a native image. Enigma itself needs no hints:
 * its metadata is generated code, found through {@code ServiceLoader}, which native-image supports.
 */
class EnigmaRuntimeHints implements RuntimeHintsRegistrar {

    @Override
    public void registerHints(RuntimeHints hints, ClassLoader classLoader) {
        new BindingReflectionHintsRegistrar().registerReflectionHints(hints.reflection(),
                QueryRequest.class, PageRequest.class, SortRequest.class, SortDirection.class,
                FilterNode.class, FilterPredicate.class, FilterGroup.class, LogicalOperator.class,
                ComparisonOperator.class, FilterValue.class, SingleValue.class, MultiValue.class, RangeValue.class,
                PageResponse.class, HierarchyNode.class);
    }
}
