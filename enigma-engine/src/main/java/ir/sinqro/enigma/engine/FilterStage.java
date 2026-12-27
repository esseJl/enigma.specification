package ir.sinqro.enigma.engine;

import ir.sinqro.enigma.exception.QueryRuleException;
import ir.sinqro.enigma.external.ExternalAttribute;
import ir.sinqro.enigma.lifecycle.DisabledFilter;
import ir.sinqro.enigma.lifecycle.FilterCondition;
import ir.sinqro.enigma.lifecycle.FilterContext;
import ir.sinqro.enigma.model.ComparisonOperator;
import ir.sinqro.enigma.model.FilterGroup;
import ir.sinqro.enigma.model.FilterNode;
import ir.sinqro.enigma.model.FilterPredicate;
import ir.sinqro.enigma.model.FilterValue;
import ir.sinqro.enigma.model.LogicalOperator;
import ir.sinqro.enigma.model.PageRequest;
import ir.sinqro.enigma.model.QueryRequest;
import ir.sinqro.enigma.model.SortRequest;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/** Stage 1 of one execution. Not thread-safe. */
final class FilterStage extends Stage implements FilterContext {

    private final QuerySettings settings;
    private final Node root;
    private final List<Leaf> leaves = new ArrayList<>();
    private final List<Term> restrictions = new ArrayList<>();
    private final Set<String> allowed = new HashSet<>();
    private final Set<String> sortTargets = new HashSet<>();
    private final List<Class<?>> allowedTypes = new ArrayList<>();
    private final ExternalAttributes external = new ExternalAttributes();
    private List<SortRequest> sort;
    private PageRequest page;
    private int nodes;

    FilterStage(QueryRequest request, Map<String, Object> attributes, QuerySettings settings) {
        super(request, attributes);
        this.settings = settings;
        this.root = request.filter() == null ? null : node(request.filter(), 0);
        this.sort = request.sort();
        this.page = request.page();
        requireSortLimit(sort);
    }

    // ------------------------------------------------------------------ the filter tree, mutable

    private sealed interface Node permits Leaf, Branch {
    }

    private record Branch(LogicalOperator operator, List<Node> children) implements Node {
    }

    private final class Leaf implements Node, FilterCondition {
        private final String clientField;
        private String field;
        private boolean renamed;
        private ComparisonOperator operator;
        private FilterValue value;
        private boolean disabled;

        Leaf(FilterPredicate predicate) {
            this.clientField = predicate.field();
            this.field = predicate.field();
            this.operator = predicate.operator();
            this.value = predicate.value();
        }

        @Override
        public String clientField() {
            return clientField;
        }

        @Override
        public String field() {
            return field;
        }

        @Override
        public ComparisonOperator operator() {
            return operator;
        }

        @Override
        public FilterValue value() {
            return value;
        }

        @Override
        public boolean isDisabled() {
            return disabled;
        }

        @Override
        public FilterCondition setDisabled(boolean disabled) {
            requireOpen();
            this.disabled = disabled;
            return this;
        }

        @Override
        public FilterCondition rename(String target) {
            requireOpen();
            this.field = requireName(target, "target");
            this.renamed = true;
            return this;
        }

        @Override
        public FilterCondition compare(ComparisonOperator operator, FilterValue value) {
            requireOpen();
            FilterPredicate checked = new FilterPredicate(field, operator, value);
            this.operator = checked.operator();
            this.value = checked.value();
            return this;
        }

        Term.Condition term() {
            return new Term.Condition(field, clientField, renamed, operator, value);
        }
    }

    private Node node(FilterNode node, int depth) {
        if (depth >= settings.maxFilterDepth()) {
            throw new QueryRuleException(
                    "Filter tree exceeds maximum allowed depth of " + settings.maxFilterDepth());
        }
        if (++nodes > settings.maxFilterNodes()) {
            throw new QueryRuleException(
                    "Filter tree exceeds maximum allowed number of nodes of " + settings.maxFilterNodes());
        }
        if (node instanceof FilterPredicate predicate) {
            Leaf leaf = new Leaf(predicate);
            leaves.add(leaf);
            return leaf;
        }
        FilterGroup group = (FilterGroup) node;
        List<Node> children = new ArrayList<>(group.children().size());
        for (FilterNode child : group.children()) {
            children.add(node(child, depth + 1));
        }
        return new Branch(group.operator(), children);
    }

    private void requireSortLimit(List<SortRequest> sort) {
        if (sort.size() > settings.maxSortFields()) {
            throw new QueryRuleException("Too many sort fields: " + sort.size()
                    + " (max allowed: " + settings.maxSortFields() + ")");
        }
    }

    // ------------------------------------------------------------------ FilterContext

    @Override
    public List<FilterCondition> conditions() {
        requireOpen();
        return List.copyOf(leaves);
    }

    @Override
    public List<FilterCondition> conditions(String field) {
        requireOpen();
        return leaves.stream().filter(leaf -> leaf.field.equals(field)).<FilterCondition>map(leaf -> leaf).toList();
    }

    @Override
    public FilterContext rename(String field, String target) {
        requireName(field, "field");
        requireName(target, "target");
        conditions(field).forEach(condition -> condition.rename(target));
        if (sort.stream().anyMatch(s -> s.field().equals(field))) {
            sort = sort.stream()
                    .map(s -> s.field().equals(field) ? new SortRequest(target, s.direction()) : s).toList();
            sortTargets.add(target);
        }
        return this;
    }

    @Override
    public FilterContext disable(String... fields) {
        for (String field : fields) {
            conditions(field).forEach(condition -> condition.setDisabled(true));
        }
        return this;
    }

    @Override
    public FilterContext allow(String... paths) {
        requireOpen();
        for (String path : paths) {
            allowed.add(requireName(path, "path"));
        }
        return this;
    }

    @Override
    public FilterContext allowFieldsOf(Class<?> dtoOrEntity) {
        requireOpen();
        allowedTypes.add(Objects.requireNonNull(dtoOrEntity, "dtoOrEntity must not be null"));
        return this;
    }

    @Override
    public FilterContext external(ExternalAttribute<?>... attributes) {
        requireOpen();
        external.add(List.of(attributes));
        return this;
    }

    @Override
    public FilterContext add(FilterNode restriction) {
        requireOpen();
        restrictions.add(Term.trusted(Objects.requireNonNull(restriction, "restriction must not be null")));
        return this;
    }

    @Override
    public List<SortRequest> sort() {
        requireOpen();
        return sort;
    }

    @Override
    public FilterContext sort(List<SortRequest> sort) {
        requireOpen();
        this.sort = List.copyOf(sort);
        return this;
    }

    @Override
    public PageRequest page() {
        requireOpen();
        return page;
    }

    @Override
    public FilterContext page(PageRequest page) {
        requireOpen();
        this.page = Objects.requireNonNull(page, "page must not be null");
        return this;
    }

    private static String requireName(String name, String what) {
        if (name == null || name.isBlank()) {
            throw new IllegalArgumentException(what + " must not be blank");
        }
        return name;
    }

    // ------------------------------------------------------------------ result

    /** Ends the stage. */
    RequestPlan finish() {
        close();
        List<DisabledFilter> disabled = new ArrayList<>();
        for (Leaf leaf : leaves) {
            if (leaf.disabled) {
                disabled.add(new DisabledFilter(leaf.field, leaf.clientField, leaf.operator, leaf.value));
            }
        }
        // One tree, so that conditions of the client and of the application on one association refer
        // to the same element.
        List<Term> terms = new ArrayList<>(restrictions);
        Term client = root == null ? null : enabled(root);
        if (client != null) {
            terms.add(client);
        }
        List<RequestPlan.Sorting> sorts = sort.stream()
                .map(s -> new RequestPlan.Sorting(s.field(), sortTargets.contains(s.field()), s.direction())).toList();
        return new RequestPlan(Term.of(LogicalOperator.AND, terms), sorts, page, allowed, allowedTypes, disabled,
                external);
    }

    private static Term enabled(Node node) {
        if (node instanceof Leaf leaf) {
            return leaf.disabled ? null : leaf.term();
        }
        Branch branch = (Branch) node;
        List<Term> children = new ArrayList<>(branch.children().size());
        for (Node child : branch.children()) {
            Term term = enabled(child);
            if (term != null) {
                children.add(term);
            }
        }
        return Term.of(branch.operator(), children);
    }
}
