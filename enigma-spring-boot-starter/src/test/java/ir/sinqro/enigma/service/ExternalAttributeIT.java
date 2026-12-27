package ir.sinqro.enigma.service;

import ir.sinqro.enigma.annotation.DtoMapper;
import ir.sinqro.enigma.annotation.IgnoreMapping;
import ir.sinqro.enigma.annotation.Mapper;
import ir.sinqro.enigma.exception.QueryRuleException;
import ir.sinqro.enigma.external.ExternalAttribute;
import ir.sinqro.enigma.grouping.HierarchyGrouping;
import ir.sinqro.enigma.model.FilterNode;
import ir.sinqro.enigma.model.PageRequest;
import ir.sinqro.enigma.model.PageResponse;
import ir.sinqro.enigma.model.QueryRequest;
import ir.sinqro.enigma.model.SortRequest;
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
import org.springframework.data.jpa.domain.Specification;
import org.springframework.data.jpa.repository.config.EnableJpaRepositories;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import java.io.Serializable;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Predicate;
import java.util.stream.IntStream;
import java.util.stream.LongStream;
import java.util.stream.Stream;

import static ir.sinqro.enigma.query.Filters.*;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Filters and orders by attributes that are not in the database. Runs on H2; set {@code ENIGMA_TEST_DB_URL}
 * (and {@code _USER}, {@code _PASSWORD}) to use another database.
 */
@SpringBootTest(classes = ExternalAttributeIT.TestConfig.class, properties = {
        "spring.datasource.url=${ENIGMA_TEST_DB_URL:jdbc:h2:mem:external;DB_CLOSE_DELAY=-1}",
        "spring.datasource.username=${ENIGMA_TEST_DB_USER:sa}",
        "spring.datasource.password=${ENIGMA_TEST_DB_PASSWORD:}",
        "spring.jpa.hibernate.ddl-auto=create-drop"
})
class ExternalAttributeIT {

    private static final int DEVICES = 60;

    @SpringBootConfiguration
    @EnableAutoConfiguration
    @EntityScan(basePackageClasses = ExternalAttributeIT.class)
    @EnableJpaRepositories(basePackageClasses = ExternalAttributeIT.class, considerNestedRepositories = true)
    @Import({DeviceService.class, SocketService.class, RackService.class})
    static class TestConfig {
    }

    enum Load {LOW, NORMAL, HIGH}

    @Entity(name = "ExtOwner")
    @Table(name = "ext_owner")
    static class Owner {
        @Id Long id;
        String name;
    }

    @Entity(name = "ExtZone")
    @Table(name = "ext_zone")
    static class Zone {
        @Id Long id;
        String name;
        @ManyToOne(fetch = FetchType.LAZY) Zone parent;
    }

    @Entity(name = "ExtDevice")
    @Table(name = "ext_device")
    static class Device {
        @Id Long id;
        String name;
        String serial;
        UUID token;
        @ManyToOne(fetch = FetchType.LAZY) Owner owner;
        @ManyToMany @JoinTable(name = "ext_device_zone") Set<Zone> zones = new HashSet<>();
    }

    @Embeddable
    record SocketId(String rack, Integer place) implements Serializable {
    }

    @Entity(name = "ExtSocket")
    @Table(name = "ext_socket")
    static class Socket {
        @EmbeddedId SocketId id;
        String name;
    }

    @Entity(name = "ExtRack")
    @Table(name = "ext_rack")
    @IdClass(RackId.class)
    static class Rack {
        @Id String room;
        @Id Integer place;
        String code;
    }

    record RackId(String room, Integer place) implements Serializable {
    }

    interface DeviceRepository extends GenericRepository<Device, Long> {
    }

    interface SocketRepository extends GenericRepository<Socket, SocketId> {
    }

    interface RackRepository extends GenericRepository<Rack, RackId> {
    }

    @DtoMapper(Device.class)
    record DeviceDto(Long id, String name, @Mapper("owner.name") String owner, @IgnoreMapping Boolean online) {
        DeviceDto withOnline(boolean value) {
            return new DeviceDto(id, name, owner, value);
        }
    }

    @DtoMapper(Device.class)
    record ZoneNameDto(Long id, @Mapper("zones.name") String zone) {
    }

    @DtoMapper(Socket.class)
    record SocketDto(String name) {
    }

    @DtoMapper(Rack.class)
    record RackDto(String room, Integer place, String code) {
    }

    @Service
    static class DeviceService extends QueryService<Device, Long, DeviceDto> {
        // Static, because the bean is a proxy, whose own fields are not set.
        static final Map<Long, String> sessions = new ConcurrentHashMap<>();
        static final Map<Long, Load> loads = new ConcurrentHashMap<>();
        static final Set<Long> presentOwners = ConcurrentHashMap.newKeySet();
        static volatile QueryRequest internal = QueryRequest.of(null);
        static volatile HierarchyGrouping grouping;

        DeviceService(DeviceRepository repository) {
            super(repository, DeviceDto.class);
        }

        @Override
        protected Collection<ExternalAttribute<?>> externalAttributes() {
            return List.of(online(), ExternalAttribute.of("load", Load.class, () -> loads),
                    ExternalAttribute.flag("ownerPresent", () -> presentOwners).keyedBy("owner.id"));
        }

        static ExternalAttribute<Boolean> online() {
            return ExternalAttribute.flag("online", sessions::keySet);
        }

        @Override
        protected QueryRequest internalFilter() {
            return internal;
        }

        @Override
        protected HierarchyGrouping grouping() {
            return grouping;
        }
    }

    @Service
    static class SocketService extends QueryService<Socket, SocketId, SocketDto> {
        SocketService(SocketRepository repository) {
            super(repository, SocketDto.class);
        }
    }

    @Service
    static class RackService extends QueryService<Rack, RackId, RackDto> {
        RackService(RackRepository repository) {
            super(repository, RackDto.class);
        }
    }

    @Autowired DeviceService devices;
    @Autowired SocketService sockets;
    @Autowired RackService racks;
    @Autowired DeviceRepository repository;
    @Autowired SpecificationBuilder specifications;
    @Autowired EntityManager em;
    @Autowired TransactionTemplate tx;

    /** Names repeat, so that only the id tells the devices of a name apart. Every seventh has no owner. */
    @BeforeEach
    void data() {
        DeviceService.sessions.clear();
        DeviceService.loads.clear();
        DeviceService.presentOwners.clear();
        DeviceService.internal = QueryRequest.of(null);
        DeviceService.grouping = null;
        for (long id = 1; id <= DEVICES; id++) {
            if (id % 3 == 0) {
                DeviceService.sessions.put(id, "session " + id);
            }
            if (id % 4 != 0) {
                DeviceService.loads.put(id, Load.values()[(int) (id % 4) - 1]);
            }
        }
        DeviceService.presentOwners.add(1L);
        tx.executeWithoutResult(s -> {
            if (em.find(Owner.class, 1L) != null) {
                return;
            }
            Owner[] owners = new Owner[3];
            Zone[] zones = new Zone[3];
            for (int i = 0; i < 3; i++) {
                owners[i] = new Owner();
                owners[i].id = (long) i;
                owners[i].name = "owner " + i;
                em.persist(owners[i]);
                zones[i] = new Zone();
                zones[i].id = (long) i;
                zones[i].name = "zone " + i;
                em.persist(zones[i]);
            }
            for (int i = 1; i <= DEVICES; i++) {
                Device device = new Device();
                device.id = (long) i;
                device.name = name(i);
                device.serial = "s" + i;
                device.token = new UUID(7, i);
                device.owner = i % 7 == 0 ? null : owners[i % 3];
                if (i % 5 != 0) {
                    device.zones.add(zones[i % 2]);
                }
                em.persist(device);
            }
            for (int i = 0; i < 6; i++) {
                Socket socket = new Socket();
                socket.id = new SocketId(i % 2 == 0 ? "a" : "b", i);
                socket.name = "socket " + i;
                em.persist(socket);
                Rack rack = new Rack();
                rack.room = i % 2 == 0 ? "a" : "b";
                rack.place = i;
                rack.code = "r" + i;
                em.persist(rack);
            }
        });
    }

    private static String name(long id) {
        return "device " + id % 5;
    }

    private boolean online(long id) {
        return DeviceService.sessions.containsKey(id);
    }

    private static QueryRequest request(FilterNode filter, int page, int size, SortRequest... sort) {
        return new QueryRequest(filter, List.of(sort), new PageRequest(page, size));
    }

    private List<Long> ids(FilterNode filter, SortRequest... sort) {
        PageResponse<DeviceDto> page = devices.query(request(filter, 0, 100, sort));
        assertThat(page.count()).isEqualTo(page.result().size());
        return page.result().stream().map(DeviceDto::id).toList();
    }

    private static List<Long> expected(Predicate<Long> filter) {
        return LongStream.rangeClosed(1, DEVICES).boxed().filter(filter).toList();
    }

    // ------------------------------------------------------------------ filter

    @Test
    void filtersByAFlag() {
        assertThat(ids(eq("online", true))).isEqualTo(expected(this::online));
        assertThat(ids(eq("online", false))).isEqualTo(expected(id -> !online(id)));
        assertThat(ids(neq("online", "true"))).isEqualTo(expected(id -> !online(id)));
        assertThat(ids(in("online", true, false))).hasSize(DEVICES);
        assertThat(ids(isNull("online"))).isEmpty();
    }

    @Test
    void combinesWithOtherFilters() {
        assertThat(ids(and(eq("online", true), eq("name", "device 1"))))
                .isEqualTo(expected(id -> online(id) && id % 5 == 1));
        assertThat(ids(or(eq("online", true), eq("name", "device 1"))))
                .isEqualTo(expected(id -> online(id) || id % 5 == 1));
        assertThat(ids(not(and(eq("online", true), eq("name", "device 1")))))
                .isEqualTo(expected(id -> !(online(id) && id % 5 == 1)));
        assertThat(ids(and(eq("online", false), gte("load", "NORMAL"))))
                .isEqualTo(expected(id -> !online(id) && (id % 4 == 2 || id % 4 == 3)));
    }

    @Test
    void combinesWithFiltersThroughCollections() {
        DeviceService.internal = QueryRequest.of(eq("zones.name", "zone 1"));
        assertThat(ids(eq("online", true))).isEqualTo(expected(id -> online(id) && id % 2 == 1 && id % 5 != 0));
        assertThat(ids(eq("ownerPresent", false), SortRequest.desc("online"))).containsExactlyInAnyOrderElementsOf(
                expected(id -> !(id % 7 != 0 && id % 3 == 1) && id % 2 == 1 && id % 5 != 0));
    }

    @Test
    void noneOrAllMayBeListed() {
        DeviceService.sessions.clear();
        assertThat(ids(eq("online", true), SortRequest.desc("online"))).isEmpty();
        assertThat(ids(eq("online", false), SortRequest.desc("online"))).isEqualTo(expected(id -> true));
        assertThat(ids(not(eq("online", false)))).isEmpty();
        expected(id -> true).forEach(id -> DeviceService.sessions.put(id, ""));
        DeviceService.sessions.put(4711L, "not in the database");
        assertThat(ids(eq("online", false), SortRequest.asc("online"))).isEmpty();
        assertThat(ids(eq("online", true), SortRequest.asc("online"))).isEqualTo(expected(id -> true));
    }

    @Test
    void entitiesWithoutAKeyAreNotLost() {
        assertThat(ids(eq("ownerPresent", true))).isEqualTo(expected(id -> id % 7 != 0 && id % 3 == 1));
        assertThat(ids(eq("ownerPresent", false))).isEqualTo(expected(id -> id % 7 == 0 || id % 3 != 1));
        assertThat(ids(not(eq("ownerPresent", true)))).isEqualTo(expected(id -> id % 7 == 0 || id % 3 != 1));
        assertThat(ids(null, SortRequest.desc("ownerPresent"))).hasSize(DEVICES).startsWith(1L, 4L, 10L);
    }

    @Test
    void moreIdsThanADatabaseHasParameters() {
        for (long id = 1_000; id < 71_000; id++) {
            DeviceService.sessions.put(id, "");
        }
        assertThat(ids(eq("online", true), SortRequest.desc("online"))).isEqualTo(expected(id -> id % 3 == 0));
        assertThat(ids(eq("online", false), SortRequest.desc("online"))).isEqualTo(expected(id -> id % 3 != 0));
    }

    @Test
    void theInternalRequestAndSpecificationsCanUseThem() {
        DeviceService.internal = new QueryRequest(eq("online", true), List.of(SortRequest.desc("load")), null);
        assertThat(ids(eq("name", "device 2"))).containsExactly(27L, 42L, 57L, 12L); // high, normal, low, none
        assertThatThrownBy(() -> ids(eq("serial", "s1"))).isInstanceOf(QueryRuleException.class);

        Specification<Device> specification = specifications.buildSpecification(
                QueryRequest.of(eq("online", true)), DeviceDto.class, List.of(DeviceService.online()));
        assertThat(repository.count(specification)).isEqualTo(DEVICES / 3);
    }

    // ------------------------------------------------------------------ order and pages

    @Test
    void sortsByStateFirstAndThenByWhatTheClientWants() {
        assertThat(ids(null, SortRequest.desc("online"))).isEqualTo(
                Stream.concat(expected(this::online).stream(), expected(id -> !online(id)).stream()).toList());
        assertThat(ids(null, SortRequest.asc("online"))).isEqualTo(
                Stream.concat(expected(id -> !online(id)).stream(), expected(this::online).stream()).toList());
        List<Long> sorted = new ArrayList<>(expected(id -> true));
        sorted.sort(Comparator.comparing(ExternalAttributeIT::name)
                .thenComparing(id -> !online(id)).thenComparing(Comparator.reverseOrder()));
        assertThat(ids(null, SortRequest.asc("name"), SortRequest.desc("online"), SortRequest.desc("id")))
                .isEqualTo(sorted);
    }

    @Test
    void pagesNeitherOverlapNorSkipWhateverTheRequest() {
        Random random = new Random(42);
        Comparator<Long> online = Comparator.comparing(this::online);
        Comparator<Long> load = Comparator.comparing(id -> DeviceService.loads.get(id));
        for (int round = 0; round < 60; round++) {
            DeviceService.sessions.clear();
            DeviceService.loads.clear();
            for (long id = 1; id <= DEVICES; id++) {
                if (random.nextInt(3) == 0) {
                    DeviceService.sessions.put(id, "");
                }
                if (random.nextInt(4) != 0) {
                    DeviceService.loads.put(id, Load.values()[random.nextInt(3)]);
                }
            }
            boolean onlineFirst = random.nextBoolean();
            boolean highFirst = random.nextBoolean();
            boolean loadCounts = random.nextBoolean();
            int excluded = random.nextInt(5);
            int size = 1 + random.nextInt(25);
            List<SortRequest> sort = new ArrayList<>();
            sort.add(onlineFirst ? SortRequest.desc("online") : SortRequest.asc("online"));
            Comparator<Long> order = onlineFirst ? online.reversed() : online;
            if (loadCounts) {
                sort.add(random.nextInt(2), highFirst ? SortRequest.desc("load") : SortRequest.asc("load"));
                Comparator<Long> byLoad = Comparator.<Long, Boolean>comparing(id -> !DeviceService.loads.containsKey(id))
                        .thenComparing((a, b) -> !DeviceService.loads.containsKey(a) || !DeviceService.loads.containsKey(b) ? 0
                                : (highFirst ? load.reversed() : load).compare(a, b));
                order = sort.get(0).field().equals("load") ? byLoad.thenComparing(order) : order.thenComparing(byLoad);
            }
            List<Long> expected = new ArrayList<>(expected(id -> id % 5 != excluded));
            expected.sort(order.thenComparing(Comparator.naturalOrder()));

            List<Long> all = new ArrayList<>();
            for (int page = 0; page * size < expected.size(); page++) {
                PageResponse<DeviceDto> response = devices.query(
                        request(neq("name", "device " + excluded), page, size, sort.toArray(SortRequest[]::new)));
                assertThat(response.count()).isEqualTo(expected.size());
                response.result().forEach(device -> all.add(device.id));
            }
            assertThat(all).as("round %s, sort %s, size %s", round, sort, size).isEqualTo(expected);
        }
    }

    @Test
    void aSnapshotKeepsPagesTogetherWhileTheStateChanges() {
        ExternalAttribute.Snapshot<Boolean> online = DeviceService.online().snapshot();
        List<DeviceDto> all = new ArrayList<>();
        for (int page = 0; page < 12; page++) {
            PageResponse<DeviceDto> response = devices.queryAs(request(null, page, 5, SortRequest.desc("online")),
                    DeviceDto.class, List.of(online)).map(d -> d.withOnline(online.valueOf(d.id)));
            assertThat(response.count()).isEqualTo(DEVICES);
            all.addAll(response.result());
            for (long id = 1; id <= DEVICES; id++) { // everything changes between two pages
                if (DeviceService.sessions.remove(id) == null) {
                    DeviceService.sessions.put(id, "");
                }
            }
        }
        assertThat(all).extracting(DeviceDto::id).isEqualTo(
                Stream.concat(expected(id -> id % 3 == 0).stream(), expected(id -> id % 3 != 0).stream()).toList());
        assertThat(all).allMatch(device -> device.online == (device.id % 3 == 0));
    }

    @Test
    void entityResultsAndTheMapShapedResponseFollowTheSameRules() {
        PageResponse<Device> page = devices.queryAs(
                request(eq("online", true), 1, 3, SortRequest.desc("load")), Device.class);
        // high: 3, 15, 27, 39, 51; normal: 6, ...
        assertThat(page.result()).extracting(d -> d.id).containsExactly(39L, 51L, 6L);
        assertThat(page.count()).isEqualTo(20);
        assertThat(devices.queryPageable(request(eq("online", true), 0, 3))).isNotEmpty();
    }

    @Test
    void groupsComeBeforeTheState() {
        DeviceService.grouping = HierarchyGrouping.of("zones", 1);
        List<Long> sorted = new ArrayList<>(expected(id -> true));
        sorted.sort(Comparator.<Long, Long>comparing(id -> id % 5 == 0 ? 2 : id % 2)
                .thenComparing(id -> !online(id)).thenComparing(Comparator.naturalOrder()));
        assertThat(ids(null, SortRequest.desc("online"))).isEqualTo(sorted);
    }

    // ------------------------------------------------------------------ keys

    @Test
    void anyUniqueAttributeCanBeTheKey() {
        List<ExternalAttribute<?>> attributes = List.of(
                ExternalAttribute.flag("bySerial", () -> List.of("s4", "s2")).keyedBy("serial"),
                ExternalAttribute.flag("byToken", () -> List.of(new UUID(7, 5), new UUID(7, 2).toString()))
                        .keyedBy("token"),
                ExternalAttribute.flag("byText", () -> List.of("9", "8")), // ids as text
                ExternalAttribute.flag("byInteger", () -> List.of(9, 7)));
        assertThat(with(eq("bySerial", true), attributes)).containsExactly(2L, 4L);
        assertThat(with(eq("byToken", true), attributes)).containsExactly(2L, 5L);
        assertThat(with(eq("byText", true), attributes)).containsExactly(8L, 9L);
        assertThat(with(eq("byInteger", true), attributes)).containsExactly(7L, 9L);
        assertThatThrownBy(() -> with(eq("wrong", true),
                List.of(ExternalAttribute.flag("wrong", () -> List.of("x")))))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("do not fit the id");
        assertThatThrownBy(() -> with(eq("wrong", true),
                List.of(ExternalAttribute.flag("wrong", Set::of).keyedBy("zones.id"))))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("to-many");
    }

    private List<Long> with(FilterNode filter, List<ExternalAttribute<?>> attributes) {
        return devices.queryAs(request(filter, 0, 100), DeviceDto.class, attributes).result().stream()
                .map(DeviceDto::id).toList();
    }

    @Test
    void embeddedIdsAreKeys() {
        var used = ExternalAttribute.flag("used", () -> Set.of(new SocketId("a", 2), new SocketId("b", 1),
                new SocketId("a", 1)));
        assertThat(sockets.queryAs(request(eq("used", true), 0, 9), SocketDto.class, List.of(used)).result())
                .extracting(SocketDto::name).containsExactly("socket 2", "socket 1");
        assertThat(sockets.queryAs(request(eq("used", false), 0, 9), SocketDto.class, List.of(used)).count())
                .isEqualTo(4);
        assertThat(sockets.queryAs(request(null, 0, 2, SortRequest.desc("used")), SocketDto.class, List.of(used))
                .result()).extracting(SocketDto::name).containsExactly("socket 2", "socket 1");
    }

    @Test
    void entitiesWithAnIdClassNeedAnotherKeyAndStillHaveAUniqueOrder() {
        assertThatThrownBy(() -> racks.queryAs(request(eq("full", true), 0, 9), RackDto.class,
                List.of(ExternalAttribute.flag("full", Set::of))))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("keyedBy");
        var full = ExternalAttribute.flag("full", () -> Set.of("r3", "r2")).keyedBy("code");
        List<String> all = new ArrayList<>();
        for (int page = 0; page < 6; page++) {
            racks.queryAs(request(null, page, 1, SortRequest.desc("full")), RackDto.class, List.of(full)).result()
                    .forEach(rack -> all.add(rack.code));
        }
        assertThat(all).containsExactly("r2", "r3", "r0", "r1", "r4", "r5"); // then by place and room
    }

    // ------------------------------------------------------------------ rules

    @Test
    void whatIsNotDeclaredIsStillRejected() {
        assertThatThrownBy(() -> ids(eq("offline", true))).isInstanceOf(QueryRuleException.class);
        assertThatThrownBy(() -> ids(null, SortRequest.asc("offline"))).isInstanceOf(QueryRuleException.class);
        assertThatThrownBy(() -> ids(eq("online", "sometimes"))).isInstanceOf(QueryRuleException.class)
                .hasMessageContaining("online");
        assertThatThrownBy(() -> ids(contains("online", "t"))).isInstanceOf(QueryRuleException.class);
        assertThatThrownBy(() -> devices.queryAs(request(null, 0, 5, SortRequest.asc("online")), ZoneNameDto.class))
                .isInstanceOf(QueryRuleException.class).hasMessageContaining("@ProjectedCollection");
        assertThat(devices.queryAs(request(eq("online", true), 0, 50), ZoneNameDto.class).result())
                .hasSize(DEVICES / 3);
    }

    // ------------------------------------------------------------------ concurrency

    @Test
    void everyRequestSeesOneStateWhileItChanges() throws Exception {
        DeviceService.sessions.clear();
        AtomicBoolean stop = new AtomicBoolean();
        ExecutorService executor = Executors.newFixedThreadPool(9);
        try {
            Future<?> writer = executor.submit(() -> {
                Random random = new Random(1);
                while (!stop.get()) {
                    long id = 1 + random.nextInt(DEVICES);
                    if (DeviceService.sessions.remove(id) == null) {
                        DeviceService.sessions.put(id, "");
                    }
                }
            });
            List<Callable<Void>> readers = IntStream.range(0, 8).<Callable<Void>>mapToObj(thread -> () -> {
                for (int round = 0; round < 60; round++) {
                    ExternalAttribute.Snapshot<Boolean> online = DeviceService.online().snapshot();
                    boolean state = (round + thread) % 2 == 0;
                    List<Long> matching = expected(id -> online.valueOf(id) == state);
                    PageResponse<DeviceDto> filtered = devices.queryAs(
                            request(eq("online", state), 0, 7), DeviceDto.class, List.of(online));
                    assertThat(filtered.count()).isEqualTo(matching.size());
                    assertThat(filtered.result()).extracting(DeviceDto::id)
                            .isEqualTo(matching.stream().limit(7).toList());

                    // Without a snapshot of its own, a query must still agree with itself.
                    PageResponse<DeviceDto> live = devices.query(
                            request(and(eq("online", state), eq("online", !state)), 0, 7, SortRequest.desc("online")));
                    assertThat(live.count()).isZero();
                    PageResponse<DeviceDto> sorted = devices.query(request(null, 0, 100, SortRequest.desc("online")));
                    assertThat(sorted.result()).extracting(DeviceDto::id).doesNotHaveDuplicates().hasSize(DEVICES);
                    PageResponse<DeviceDto> first = devices.query(request(
                            or(eq("online", state), eq("online", !state)), 0, 7, SortRequest.desc("online")));
                    assertThat(first.count()).isEqualTo(DEVICES);
                }
                return null;
            }).toList();
            for (Future<Void> reader : executor.invokeAll(readers)) {
                reader.get();
            }
            stop.set(true);
            writer.get();
        } finally {
            stop.set(true);
            executor.shutdownNow();
        }
    }
}
