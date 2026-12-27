package ir.sinqro.enigma.contract;

import ir.sinqro.enigma.annotation.DisableSpecificationQuery;
import ir.sinqro.enigma.annotation.DtoMapper;
import ir.sinqro.enigma.annotation.HierarchyPath;
import ir.sinqro.enigma.annotation.IgnoreMapping;
import ir.sinqro.enigma.annotation.Mapper;
import ir.sinqro.enigma.annotation.ProjectedCollection;
import ir.sinqro.enigma.contract.Library.Book;
import ir.sinqro.enigma.contract.Library.Category;
import ir.sinqro.enigma.contract.Library.Copy;
import ir.sinqro.enigma.grouping.HierarchyNode;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Set;

/** The DTOs. */
public final class Dtos {

    private Dtos() {
    }

    public record PublisherDto(Long id, String name, String contract) {
    }

    public record CategoryRef(Long id, String name) {
    }

    /** A class with private fields, setters, a nested object, collections and an ignored field. */
    @DtoMapper(Book.class)
    public static class BookDto {
        private Long id;
        private String title;
        @Mapper("price.amount")
        private BigDecimal amount;
        private LocalDate published;
        private boolean available;
        private PublisherDto publisher;
        @ProjectedCollection(orderBy = "name")
        private List<CategoryRef> categories;
        @ProjectedCollection
        private Set<String> formats;
        @IgnoreMapping(reason = "computed by the application")
        private String recommendation = "ask a librarian";

        public Long getId() { return id; }
        public void setId(Long id) { this.id = id; }
        public String getTitle() { return title; }
        public void setTitle(String title) { this.title = title; }
        public BigDecimal getAmount() { return amount; }
        public void setAmount(BigDecimal amount) { this.amount = amount; }
        public LocalDate getPublished() { return published; }
        public void setPublished(LocalDate published) { this.published = published; }
        public boolean isAvailable() { return available; }
        public void setAvailable(boolean available) { this.available = available; }
        public PublisherDto getPublisher() { return publisher; }
        public void setPublisher(PublisherDto publisher) { this.publisher = publisher; }
        public List<CategoryRef> getCategories() { return categories; }
        public void setCategories(List<CategoryRef> categories) { this.categories = categories; }
        public Set<String> getFormats() { return formats; }
        public void setFormats(Set<String> formats) { this.formats = formats; }
        public String getRecommendation() { return recommendation; }
        public void setRecommendation(String recommendation) { this.recommendation = recommendation; }
    }

    /** Without an id: different books may look the same. */
    @DtoMapper(Book.class)
    public record TitleDto(String title, @DisableSpecificationQuery(reason = "not indexed") LocalDate published,
                           @Mapper("categories.name") List<String> categoryNames,
                           @IgnoreMapping String recommendation) {
    }

    @DtoMapper(Book.class)
    public record GroupedBookDto(Long id, String title, @HierarchyPath List<HierarchyNode> path) {
    }

    /** Recursive. */
    @DtoMapper(Category.class)
    public record CategoryDto(Long id, String name, @Mapper("parent.id") Long parentId,
                              @ProjectedCollection(orderBy = "name", activeField = "disabledAt")
                              List<CategoryDto> children) {
    }

    @DtoMapper(Copy.class)
    public record CopyDto(String shelf, int slot, List<CategoryRef> labels) {
    }

    // ------------------------------------------------------------------ results of query lifecycles

    public record PublisherStats(String publisher, long books, BigDecimal revenue, String firstTitle) {
    }

    /** A response that is not a {@code PageResponse}. */
    public record StatsReport(List<PublisherStats> publishers, long total, boolean more, List<String> notApplied) {
    }

    public record CategoryStats(Long id, String name, long books) {
    }

    public record BookStats(Long id, String title, String publisher, long categories) {
    }

    public record NamedThing(String name, String kind) {
    }
}
