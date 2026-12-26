package ir.sinqro.enigma.contract;

import ir.sinqro.enigma.annotation.DisableSpecificationQuery;
import jakarta.persistence.CollectionTable;
import jakarta.persistence.Column;
import jakarta.persistence.ElementCollection;
import jakarta.persistence.Embeddable;
import jakarta.persistence.Embedded;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.Id;
import jakarta.persistence.IdClass;
import jakarta.persistence.JoinTable;
import jakarta.persistence.ManyToMany;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.OneToMany;
import jakarta.persistence.Table;
import jakarta.persistence.Transient;

import java.io.Serializable;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;

/** The entities. */
public final class Library {

    private Library() {
    }

    public enum Format {PAPER, EBOOK, AUDIO}

    @Embeddable
    public static class Price {
        @Column(name = "price_amount")
        public BigDecimal amount;
        @Column(name = "price_currency")
        public String currency;
    }

    @Entity(name = "Publisher")
    @Table(name = "ct_publisher")
    public static class Publisher {
        @Id
        public Long id;
        public String name;
        @DisableSpecificationQuery(reason = "confidential")
        public String contract;
    }

    @Entity(name = "Category")
    @Table(name = "ct_category")
    public static class Category {
        @Id
        public Long id;
        public String name;
        @ManyToOne(fetch = FetchType.LAZY)
        public Category parent;
        @OneToMany(mappedBy = "parent")
        public List<Category> children = new ArrayList<>();
        public LocalDateTime disabledAt;
    }

    @Entity(name = "Book")
    @Table(name = "ct_book")
    public static class Book {
        @Id
        public Long id;
        public String title;
        @Embedded
        public Price price;
        public LocalDate published;
        public boolean available;
        @ManyToOne(fetch = FetchType.LAZY)
        public Publisher publisher;
        @ManyToMany
        @JoinTable(name = "ct_book_category")
        public Set<Category> categories = new HashSet<>();
        @ElementCollection
        @CollectionTable(name = "ct_book_format")
        @Enumerated(EnumType.STRING)
        @Column(name = "book_format")
        public Set<Format> formats = new HashSet<>();
        /** Not a column. */
        @Transient
        public String recommendation;
    }

    /** Id class; plain so that every JPA provider version can use it. */
    public static class CopyId implements Serializable {
        private static final long serialVersionUID = 1L;
        public String shelf;
        public Integer slot;

        public CopyId() {
        }

        @Override
        public boolean equals(Object o) {
            return o instanceof CopyId c && Objects.equals(shelf, c.shelf) && Objects.equals(slot, c.slot);
        }

        @Override
        public int hashCode() {
            return Objects.hash(shelf, slot);
        }
    }

    @Entity(name = "Copy")
    @Table(name = "ct_copy")
    @IdClass(CopyId.class)
    public static class Copy {
        @Id
        public String shelf;
        @Id
        public Integer slot;
        @ManyToMany
        @JoinTable(name = "ct_copy_category")
        public Set<Category> labels = new HashSet<>();
    }
}
