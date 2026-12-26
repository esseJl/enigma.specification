package ir.sinqro.enigma.metadata;

import ir.sinqro.enigma.annotation.DtoMapper;
import ir.sinqro.enigma.annotation.Mapper;
import ir.sinqro.enigma.annotation.ProjectedCollection;
import ir.sinqro.enigma.metadata.CollectionProjectionPlan.*;
import org.junit.jupiter.api.Test;

import java.util.*;
import java.util.concurrent.*;

import static org.assertj.core.api.Assertions.assertThat;

class CollectionProjectionPlanTest {

    static class Role { Long id; String name; }

    static class UserRole { Role role; Set<String> permissions; }

    static class User { Long id; Set<UserRole> userRoles; List<String> tags; Set<User> friends; }

    record RoleDto(@Mapper("role.id") Long id, @Mapper("role.name") String name,
                   @ProjectedCollection Set<String> permissions) {}

    @DtoMapper(User.class)
    record UserDto(Long id,
                   @ProjectedCollection(orderBy = "role.name") @Mapper("userRoles") Set<RoleDto> roles) {}

    @DtoMapper(User.class)
    static class Legacy { Long id; List<String> tags = new ArrayList<>(); }

    @DtoMapper(User.class)
    static class Cycle { Long id; @ProjectedCollection Set<Cycle> friends; }

    private final MetadataRegistry registry = MetadataRegistry.load(getClass().getClassLoader());

    private CollectionProjectionPlan planFor(Class<?> dto) {
        return registry.require(dto).collections();
    }

    @Test
    void buildsNestedPlanFromAnnotations() {
        CollectionPlan roles = planFor(UserDto.class).collections().get(0);
        assertThat(roles.path()).isEqualTo("userRoles");
        assertThat(roles.container()).isEqualTo(ContainerKind.SET);
        assertThat(roles.orderBy()).isEqualTo("role.name");
        DtoElement element = (DtoElement) roles.element();
        assertThat(element.scalars()).extracting(ScalarField::path).containsExactly("role.id", "role.name");
        assertThat(element.nested()).singleElement().satisfies(n -> {
            assertThat(n.path()).isEqualTo("permissions");
            assertThat(n.element()).isEqualTo(new ScalarElement(String.class));
        });
    }

    @Test
    void collectionsWithoutTheAnnotationAreNotLoaded() {
        assertThat(planFor(Legacy.class).hasCollections()).isFalse();
    }

    @Test
    void plansSelfReferenceAsRecursiveElement() {
        CollectionProjectionPlan plan = planFor(Cycle.class);
        CollectionPlan self = plan.collections().get(0);
        assertThat(self.element()).isEqualTo(new RecursiveElement(Cycle.class));
        assertThat(plan.dtoElementOf(self).nested()).singleElement().isSameAs(self);
    }

    @Test
    void nonRecursivePlansHaveNoDefinitions() {
        assertThat(planFor(UserDto.class).isRecursive()).isFalse();
    }

    @Test
    void isSafeUnderConcurrentFirstUse() throws Exception {
        int threads = 32;
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch start = new CountDownLatch(1);
        List<Future<CollectionProjectionPlan>> futures = new ArrayList<>();
        for (int i = 0; i < threads; i++) {
            futures.add(pool.submit(() -> {
                start.await();
                return planFor(UserDto.class);
            }));
        }
        start.countDown();
        Set<CollectionProjectionPlan> plans = Collections.newSetFromMap(new IdentityHashMap<>());
        for (Future<CollectionProjectionPlan> f : futures) {
            plans.add(f.get());
        }
        pool.shutdown();
        assertThat(plans).hasSize(1);
    }
}
