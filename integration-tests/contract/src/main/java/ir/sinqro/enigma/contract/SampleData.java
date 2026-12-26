package ir.sinqro.enigma.contract;

import ir.sinqro.enigma.contract.Library.Book;
import ir.sinqro.enigma.contract.Library.Category;
import ir.sinqro.enigma.contract.Library.Copy;
import ir.sinqro.enigma.contract.Library.Format;
import ir.sinqro.enigma.contract.Library.Price;
import ir.sinqro.enigma.contract.Library.Publisher;
import jakarta.persistence.EntityManager;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Set;

/**
 * <pre>
 * 1 Fiction ── 2 Crime ── 3 Nordic
 *           └─ 6 Retired (disabled)
 * 4 Science ── 5 Physics
 * </pre>
 */
public final class SampleData {

    private final EntityManager em;

    private SampleData(EntityManager em) {
        this.em = em;
    }

    /** Call within a transaction. */
    public static void load(EntityManager em) {
        new SampleData(em).load();
    }

    private void load() {
        Category fiction = category(1, "Fiction", null);
        Category crime = category(2, "Crime", fiction);
        Category nordic = category(3, "Nordic", crime);
        Category science = category(4, "Science", null);
        Category physics = category(5, "Physics", science);
        category(6, "Retired", fiction, LocalDateTime.of(2020, 1, 1, 0, 0));

        Publisher p = new Publisher();
        p.id = 1L;
        p.name = "Nashr";
        p.contract = "secret";
        em.persist(p);

        book(1, "Snow", "30.00", 2001, true, p, Set.of(Format.PAPER, Format.EBOOK), fiction, crime, nordic);
        book(2, "Same", "20.00", 2002, true, p, Set.of(Format.PAPER), fiction, crime);
        book(3, "Same", "10.00", 2002, false, null, Set.of(Format.AUDIO), fiction, crime);
        book(4, "Quanta", "50.50", 2010, true, p, Set.of(), science, physics);
        book(5, "100% proof_", "5.00", 2015, false, null, Set.of());

        copy("A", 1, fiction, crime);
        copy("A", 2, science);
        copy("B", 1);
    }

    private Category category(long id, String name, Category parent) {
        return category(id, name, parent, null);
    }

    private Category category(long id, String name, Category parent, LocalDateTime disabledAt) {
        Category c = new Category();
        c.id = id;
        c.name = name;
        c.parent = parent;
        c.disabledAt = disabledAt;
        em.persist(c);
        return c;
    }

    private void book(long id, String title, String price, int year, boolean available, Publisher publisher,
                      Set<Format> formats, Category... categories) {
        Book b = new Book();
        b.id = id;
        b.title = title;
        b.price = new Price();
        b.price.amount = new BigDecimal(price);
        b.price.currency = "EUR";
        b.published = LocalDate.of(year, 1, 1);
        b.available = available;
        b.publisher = publisher;
        b.formats.addAll(formats);
        b.categories.addAll(List.of(categories));
        em.persist(b);
    }

    private void copy(String shelf, int slot, Category... labels) {
        Copy c = new Copy();
        c.shelf = shelf;
        c.slot = slot;
        c.labels.addAll(List.of(labels));
        em.persist(c);
    }
}
