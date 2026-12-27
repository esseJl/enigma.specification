package ir.sinqro.enigma.service;

import ir.sinqro.enigma.annotation.DtoMapper;
import ir.sinqro.enigma.annotation.IgnoreMapping;
import ir.sinqro.enigma.annotation.Mapper;
import ir.sinqro.enigma.annotation.ProjectedCollection;
import ir.sinqro.enigma.exception.QueryRuleException;
import ir.sinqro.enigma.model.FilterNode;
import ir.sinqro.enigma.model.PageRequest;
import ir.sinqro.enigma.model.PageResponse;
import ir.sinqro.enigma.model.QueryRequest;
import ir.sinqro.enigma.model.SortRequest;
import ir.sinqro.enigma.query.Filters;
import ir.sinqro.enigma.repository.GenericRepository;
import ir.sinqro.enigma.specification.SpecificationBuilder;
import jakarta.persistence.*;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.SpringBootConfiguration;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.persistence.autoconfigure.EntityScan;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.data.domain.Page;
import org.springframework.data.jpa.repository.config.EnableJpaRepositories;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;

import java.io.Serializable;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Behaviour of complete queries: which rows, how often, in which order. Runs on H2; set
 * {@code ENIGMA_TEST_DB_URL} (and {@code _USER}, {@code _PASSWORD}) to use another database.
 */
@SpringBootTest(classes = QuerySemanticsIT.TestConfig.class, properties = {
        "spring.datasource.url=${ENIGMA_TEST_DB_URL:jdbc:h2:mem:semantics;DB_CLOSE_DELAY=-1}",
        "spring.datasource.username=${ENIGMA_TEST_DB_USER:sa}",
        "spring.datasource.password=${ENIGMA_TEST_DB_PASSWORD:}",
        "spring.jpa.hibernate.ddl-auto=create-drop"
})
class QuerySemanticsIT {

    @SpringBootConfiguration
    @EnableAutoConfiguration
    @EntityScan(basePackageClasses = QuerySemanticsIT.class)
    @EnableJpaRepositories(basePackageClasses = QuerySemanticsIT.class, considerNestedRepositories = true)
    @Import({BookService.class, ExemplarService.class})
    static class TestConfig {
    }

    @Entity
    @Table(name = "sem_book")
    static class Book {
        @Id @GeneratedValue Long id;
        String title;
        BigDecimal price;
        Instant publishedAt = Instant.EPOCH;
        @ManyToOne(fetch = FetchType.LAZY) Publisher publisher;
        @ManyToMany Set<Tag> tags = new HashSet<>();
        @Transient String recommendation;
    }

    @Entity
    @Table(name = "sem_publisher")
    static class Publisher {
        @Id @GeneratedValue Long id;
        String name;
    }

    @Entity
    @Table(name = "sem_tag")
    static class Tag {
        @Id @GeneratedValue Long id;
        String name;
    }

    record ExemplarId(String shelf, Integer position) implements Serializable {
    }

    @Entity
    @Table(name = "sem_exemplar")
    @IdClass(ExemplarId.class)
    static class Exemplar {
        @Id @Column(name = "shelf_code") String shelf;
        @Id @Column(name = "pos") Integer position;
        @ManyToMany Set<Tag> tags = new HashSet<>();
    }

    interface BookRepository extends GenericRepository<Book, Long> {
        @Override
        @org.springframework.data.jpa.repository.EntityGraph(attributePaths = "publisher")
        Page<Book> findAll(org.springframework.data.jpa.domain.Specification<Book> spec,
                           org.springframework.data.domain.Pageable pageable);
    }

    interface ExemplarRepository extends GenericRepository<Exemplar, ExemplarId> {
    }

    /** Deliberately without an id. */
    @DtoMapper(Book.class)
    record TitleDto(String title, @Mapper("tags.name") List<String> tags) {
    }

    record PublisherDto(Long id, String name) {
    }

    record TagDto(String name) {
    }

    @DtoMapper(Book.class)
    static class BookDto {
        Long id;
        String title;
        BigDecimal price;
        PublisherDto publisher;
        @ProjectedCollection(orderBy = "name") List<TagDto> tags;
        @IgnoreMapping String recommendation = "none";
    }

    @DtoMapper(Exemplar.class)
    record ExemplarDto(String shelf, Integer position, List<TagDto> tags) {
    }

    @Service
    static class BookService extends QueryService<Book, Long, BookDto> {
        static final ThreadLocal<QueryRequest> internal = ThreadLocal.withInitial(() -> QueryRequest.of(null));

        BookService(BookRepository repository) {
            super(repository, BookDto.class);
        }

        @Override
        protected QueryRequest internalFilter() {
            return internal.get();
        }
    }

    @Service
    static class ExemplarService extends QueryService<Exemplar, ExemplarId, ExemplarDto> {
        ExemplarService(ExemplarRepository repository) {
            super(repository, ExemplarDto.class);
        }
    }

    @Autowired BookService books;
    @Autowired ExemplarService exemplars;
    @Autowired BookRepository repository;
    @Autowired SpecificationBuilder specifications;
    @Autowired EntityManager em;
    @Autowired TransactionTemplate tx;

    @BeforeEach
    void data() {
        BookService.internal.remove();
        tx.executeWithoutResult(s -> {
            em.createQuery("select b from QuerySemanticsIT$Book b", Book.class).getResultList().forEach(em::remove);
            em.createQuery("select e from QuerySemanticsIT$Exemplar e", Exemplar.class).getResultList().forEach(em::remove);
            em.flush();
            em.createQuery("delete from QuerySemanticsIT$Tag").executeUpdate();
            em.createQuery("delete from QuerySemanticsIT$Publisher").executeUpdate();
            Tag a = tag("a"), b = tag("b"), c = tag("c");
            Publisher p = new Publisher();
            p.name = "Nashr";
            em.persist(p);
            book("100% java", 30, p, a, b, c);
            book("same", 20, p, a, b);
            book("same", 10, null, b, c);
            book("untagged_x", 5, null);
            exemplar("A", 1, a, b);
            exemplar("A", 2, b, c);
            exemplar("B", 1);
        });
    }

    // ------------------------------------------------------------------ one row per entity

    @Test
    void equalProjectionsOfDifferentEntitiesAreAllReturned() {
        PageResponse<TitleDto> page = books.queryAs(request(Filters.eq("tags", "b"), "title"), TitleDto.class);
        assertThat(page.result()).extracting(TitleDto::title).containsExactly("100% java", "same", "same");
        assertThat(page.count()).isEqualTo(3);
    }

    @Test
    void collectionFiltersCombineWithASortOnAColumnThatIsNotSelected() {
        BookService.internal.set(new QueryRequest(Filters.isNotNull("tags.name"), List.of(SortRequest.desc("price")), null));
        PageResponse<TitleDto> page = books.queryAs(QueryRequest.of(Filters.in("tags", "a", "b")), TitleDto.class);
        assertThat(page.result()).hasSize(3);
        assertThat(page.result().get(0).title()).isEqualTo("100% java");
    }

    @Test
    void sortingThroughACollectionUsesTheExtremeValueAndRepeatsNoRow() {
        assertThat(ids(new QueryRequest(Filters.isNotNull("tags"), List.of(SortRequest.asc("tags.name")), null)))
                .hasSize(3).doesNotHaveDuplicates();
        PageResponse<BookDto> descending = books.query(new QueryRequest(Filters.neq("title", "untagged_x"),
                List.of(SortRequest.desc("tags.name"), SortRequest.asc("price")), null));
        // greatest tag: c, c, b
        assertThat(descending.result()).extracting(d -> d.price.intValue()).containsExactly(10, 30, 20);
    }

    @Test
    void entityResultsFollowTheSameRules() {
        QueryRequest request = new QueryRequest(Filters.in("tags.name", "a", "b", "c"),
                List.of(SortRequest.asc("tags.name"), SortRequest.asc("price")), new PageRequest(0, 2));
        PageResponse<Book> page = books.queryAs(request, Book.class);
        assertThat(page.result()).extracting(b -> b.price.intValue()).containsExactly(20, 30);
        assertThat(page.count()).isEqualTo(3);
        assertThat(page.result().get(0).publisher.name).isEqualTo("Nashr"); // entity graph of the repository
    }

    @Test
    void compositeIdsAreSupportedInCollectionFiltersAndSorts() {
        PageResponse<ExemplarDto> page = exemplars.query(new QueryRequest(Filters.in("tags.name", "a", "b", "c"),
                List.of(SortRequest.desc("tags.name")), null));
        assertThat(page.result()).extracting(ExemplarDto::position).containsExactly(2, 1);
        assertThat(page.count()).isEqualTo(2);
    }

    // ------------------------------------------------------------------ pages

    @Test
    void pagesWithoutASortNeitherOverlapNorSkip() {
        List<Long> all = new ArrayList<>();
        for (int i = 0; i < 4; i++) {
            PageResponse<BookDto> page = books.query(new QueryRequest(null, null, new PageRequest(i, 1)));
            assertThat(page.count()).isEqualTo(4);
            page.result().forEach(b -> all.add(b.id));
        }
        assertThat(all).hasSize(4).isSorted().doesNotHaveDuplicates();
    }

    @Test
    void countsAreCorrectOnTheLastAndBeyondTheLastPage() {
        assertThat(books.query(new QueryRequest(null, null, new PageRequest(1, 3))).count()).isEqualTo(4);
        assertThat(books.query(new QueryRequest(null, null, new PageRequest(5, 3))).count()).isEqualTo(4);
    }

    @Test
    void repeatedSortFieldsAreHarmless() {
        assertThat(books.query(new QueryRequest(null,
                List.of(SortRequest.asc("price"), SortRequest.desc("price")), null)).result().get(0).price)
                .isEqualByComparingTo("5");
    }

    // ------------------------------------------------------------------ operators

    @Test
    void likeAcceptsWildcardsAndEscapes() {
        assertThat(titles(Filters.like("title", "S%E"))).containsExactly("same", "same");
        assertThat(titles(Filters.like("title", "sam_"))).hasSize(2);
        assertThat(titles(Filters.like("title", "%\\%%"))).containsExactly("100% java");
        assertThat(titles(Filters.notLike("title", "%a%"))).isEmpty();
        assertThat(titles(Filters.contains("title", "d_"))).containsExactly("untagged_x");
        assertThat(titles(Filters.like("title", "back\\slash"))).isEmpty();
    }

    @Test
    void fieldsThatAreNotDeclaredAreRejected() {
        for (String field : List.of("publishedAt", "recommendation", "publisher.secret", "title; drop table x")) {
            assertThatThrownBy(() -> books.query(QueryRequest.of(Filters.eq(field, "x"))))
                    .isInstanceOf(QueryRuleException.class);
            assertThatThrownBy(() -> books.query(request(null, field))).isInstanceOf(QueryRuleException.class);
        }
    }

    // ------------------------------------------------------------------ mapping

    @Test
    void mapsNestedObjectsCollectionsAndIgnoredFields() {
        BookDto java = books.query(QueryRequest.of(Filters.startsWith("title", "100"))).result().get(0);
        assertThat(java.publisher.name()).isEqualTo("Nashr");
        assertThat(java.tags).extracting(TagDto::name).containsExactly("a", "b", "c");
        assertThat(java.recommendation).isEqualTo("none");
        BookDto untagged = books.query(QueryRequest.of(Filters.startsWith("title", "unt"))).result().get(0);
        assertThat(untagged.publisher).isNull();
        assertThat(untagged.tags).isEmpty();
    }

    @Test
    void theDefaultResponseShapeNeedsNoBean() {
        Map<String, Object> response = books.queryPageable(new QueryRequest(null, null, new PageRequest(1, 3)));
        assertThat(response).containsEntry("currentPage", 1).containsEntry("count", 4L)
                .containsEntry("totalPages", 2).containsEntry("size", 3).containsKey("result");
    }

    @Test
    void specificationsWorkWithPlainRepositoryCalls() {
        assertThat(repository.count(specifications.buildSpecification(
                QueryRequest.of(Filters.in("tags.name", "a", "b")), BookDto.class))).isEqualTo(3);
        assertThat(repository.count(specifications.buildSpecification(null, BookDto.class))).isEqualTo(4);
    }

    @Test
    void requestsCanBeReadFromJson() {
        QueryRequest request = JsonMapper.shared().readValue("""
                {"filter": {"type": "GROUP", "operator": "and", "children": [
                    {"type": "PREDICATE", "field": "price", "operator": "between",
                     "value": {"type": "RANGE", "lower": 10, "upper": "20.00"}},
                    {"type": "PREDICATE", "field": "tags.name", "operator": "in",
                     "value": {"type": "MULTI", "values": ["a", "c"]}}]},
                 "sort": [{"field": "price", "direction": "desc"}], "page": {"page": 0, "size": 5}}""",
                QueryRequest.class);
        PageResponse<BookDto> page = books.query(request);
        assertThat(page.result()).extracting(b -> b.price.intValue()).containsExactly(20, 10);
        assertThat(JsonMapper.shared().writeValueAsString(page)).contains("\"count\":2");
    }

    // ------------------------------------------------------------------ concurrency

    @Test
    void oneServiceServesManyThreads() throws Exception {
        List<Long> expected = ids(request(Filters.eq("tags.name", "b"), "title"));
        ExecutorService pool = Executors.newFixedThreadPool(16);
        try {
            Callable<List<Long>> query = () -> ids(request(Filters.eq("tags.name", "b"), "title"));
            List<Future<List<Long>>> results = pool.invokeAll(Collections.nCopies(400, query));
            for (Future<List<Long>> result : results) {
                assertThat(result.get()).isEqualTo(expected);
            }
        } finally {
            pool.shutdown();
        }
    }

    // ------------------------------------------------------------------ helpers

    private static QueryRequest request(FilterNode filter, String sort) {
        return new QueryRequest(filter, List.of(SortRequest.asc(sort)), null);
    }

    private List<Long> ids(QueryRequest request) {
        return books.query(request).result().stream().map(b -> b.id).toList();
    }

    private List<String> titles(FilterNode filter) {
        return books.query(QueryRequest.of(filter)).result().stream().map(b -> b.title).toList();
    }

    private Tag tag(String name) {
        Tag t = new Tag();
        t.name = name;
        em.persist(t);
        return t;
    }

    private void book(String title, int price, Publisher publisher, Tag... tags) {
        Book b = new Book();
        b.title = title;
        b.price = BigDecimal.valueOf(price);
        b.publisher = publisher;
        b.tags.addAll(List.of(tags));
        em.persist(b);
    }

    private void exemplar(String shelf, int position, Tag... tags) {
        Exemplar e = new Exemplar();
        e.shelf = shelf;
        e.position = position;
        e.tags.addAll(List.of(tags));
        em.persist(e);
    }
}
