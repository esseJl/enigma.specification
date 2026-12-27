package ir.sinqro.enigma.lifecycle;

import ir.sinqro.enigma.annotation.DisableSpecificationQuery;
import ir.sinqro.enigma.annotation.DtoMapper;
import ir.sinqro.enigma.annotation.Mapper;
import jakarta.persistence.ElementCollection;
import jakarta.persistence.Entity;
import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.Id;
import jakarta.persistence.IdClass;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.OneToMany;
import jakarta.persistence.PersistenceConfiguration;
import jakarta.persistence.Table;

import java.io.Serializable;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;

/** Entities and data of the lifecycle tests. */
final class Shop {

    private Shop() {
    }

    enum Status {OPEN, PAID, CANCELLED}

    @Entity(name = "Customer")
    @Table(name = "lc_customer")
    static class Customer {
        @Id
        Long id;
        String name;
        String city;
        @DisableSpecificationQuery(reason = "confidential")
        String taxNumber;
        @ManyToOne(fetch = FetchType.LAZY)
        Customer referredBy;
        @OneToMany(mappedBy = "customer")
        List<Purchase> purchases = new ArrayList<>();
    }

    @Entity(name = "Purchase")
    @Table(name = "lc_purchase")
    static class Purchase {
        @Id
        Long id;
        String number;
        @Enumerated(EnumType.STRING)
        Status status;
        LocalDate placed;
        @DisableSpecificationQuery(reason = "internal")
        String note;
        @ManyToOne(fetch = FetchType.LAZY)
        Customer customer;
        @OneToMany(mappedBy = "purchase")
        List<Line> lines = new ArrayList<>();
        @ElementCollection
        Set<String> tags = new HashSet<>();
    }

    @Entity(name = "Line")
    @Table(name = "lc_line")
    static class Line {
        @Id
        Long id;
        @ManyToOne(fetch = FetchType.LAZY)
        Purchase purchase;
        String product;
        int quantity;
        BigDecimal price;
    }

    static class SlotId implements Serializable {
        private static final long serialVersionUID = 1L;
        String shelf;
        Integer position;

        @Override
        public boolean equals(Object o) {
            return o instanceof SlotId s && Objects.equals(shelf, s.shelf) && Objects.equals(position, s.position);
        }

        @Override
        public int hashCode() {
            return Objects.hash(shelf, position);
        }
    }

    @Entity(name = "Slot")
    @Table(name = "lc_slot")
    @IdClass(SlotId.class)
    static class Slot {
        @Id
        String shelf;
        @Id
        Integer position;
        String product;
        @ManyToOne(fetch = FetchType.LAZY)
        Slot parent;
        @OneToMany(mappedBy = "parent")
        List<Slot> children = new ArrayList<>();
        @ElementCollection
        Set<String> labels = new HashSet<>();
    }

    @DtoMapper(Purchase.class)
    record PurchaseDto(Long id, String number, Status status, @Mapper("customer.name") String buyer,
                       @DisableSpecificationQuery(reason = "not indexed") LocalDate placed,
                       @Mapper("lines.product") List<String> products) {
    }

    /** Uses H2, or the database given by {@code ENIGMA_TEST_DB_URL} (and {@code _USER}, {@code _PASSWORD}). */
    static EntityManagerFactory create(String database) {
        EntityManagerFactory factory = new PersistenceConfiguration(database)
                .managedClass(Customer.class).managedClass(Purchase.class).managedClass(Line.class)
                .managedClass(Slot.class)
                .property("jakarta.persistence.jdbc.url",
                        setting("ENIGMA_TEST_DB_URL", "jdbc:h2:mem:" + database + ";DB_CLOSE_DELAY=-1"))
                .property("jakarta.persistence.jdbc.user", setting("ENIGMA_TEST_DB_USER", "sa"))
                .property("jakarta.persistence.jdbc.password", setting("ENIGMA_TEST_DB_PASSWORD", ""))
                .property("jakarta.persistence.schema-generation.database.action", "drop-and-create")
                .property("hibernate.connection.pool_size", "16")
                .property("hibernate.generate_statistics", "true")
                .createEntityManagerFactory();
        try (EntityManager em = factory.createEntityManager()) {
            em.getTransaction().begin();
            fill(em);
            em.getTransaction().commit();
        }
        return factory;
    }

    private static String setting(String name, String fallback) {
        return System.getenv().getOrDefault(name, fallback);
    }

    /**
     * <pre>
     * P-1 PAID      Ada   (Paris)   pen x2 à 1, ink x1 à 5       gift
     * P-2 OPEN      Ada   (Paris)   pen x10 à 1                  gift, urgent
     * P-3 PAID      Bob   (Berlin)  desk x1 à 100
     * P-4 CANCELLED Bob   (Berlin)  ink x3 à 5, desk x1 à 100    urgent
     * P-5 OPEN      -               no lines
     *
     * Slots A0, B1, A2, B3, A4, B5 with "label 0" to "label 5"; A0 is the parent of the others.
     * </pre>
     */
    private static void fill(EntityManager em) {
        Customer ada = customer(em, 1, "Ada", "Paris", null);
        Customer bob = customer(em, 2, "Bob", "Berlin", ada);
        customer(em, 3, "Cid", "Paris", bob);
        Purchase p1 = purchase(em, 1, Status.PAID, ada, "gift");
        line(em, 1, p1, "pen", 2, "1.00");
        line(em, 2, p1, "ink", 1, "5.00");
        Purchase p2 = purchase(em, 2, Status.OPEN, ada, "gift", "urgent");
        line(em, 3, p2, "pen", 10, "1.00");
        Purchase p3 = purchase(em, 3, Status.PAID, bob);
        line(em, 4, p3, "desk", 1, "100.00");
        Purchase p4 = purchase(em, 4, Status.CANCELLED, bob, "urgent");
        line(em, 5, p4, "ink", 3, "5.00");
        line(em, 6, p4, "desk", 1, "100.00");
        purchase(em, 5, Status.OPEN, null);
        Slot first = null;
        for (int i = 0; i < 6; i++) {
            Slot slot = new Slot();
            slot.shelf = i % 2 == 0 ? "A" : "B";
            slot.position = i;
            slot.product = "same";
            slot.parent = first;
            slot.labels.add("label " + i);
            em.persist(slot);
            first = first == null ? slot : first;
        }
    }

    private static Customer customer(EntityManager em, long id, String name, String city, Customer referredBy) {
        Customer customer = new Customer();
        customer.id = id;
        customer.name = name;
        customer.city = city;
        customer.taxNumber = "T" + id;
        customer.referredBy = referredBy;
        em.persist(customer);
        return customer;
    }

    private static Purchase purchase(EntityManager em, long id, Status status, Customer customer, String... tags) {
        Purchase purchase = new Purchase();
        purchase.id = id;
        purchase.number = "P-" + id;
        purchase.status = status;
        purchase.placed = LocalDate.of(2026, 1, (int) id);
        purchase.note = "n" + id;
        purchase.customer = customer;
        purchase.tags.addAll(List.of(tags));
        em.persist(purchase);
        return purchase;
    }

    private static void line(EntityManager em, long id, Purchase purchase, String product, int quantity, String price) {
        Line line = new Line();
        line.id = id;
        line.purchase = purchase;
        line.product = product;
        line.quantity = quantity;
        line.price = new BigDecimal(price);
        em.persist(line);
    }
}
