package ir.sinqro.enigma.service;

import ir.sinqro.enigma.lifecycle.FilterContext;
import ir.sinqro.enigma.lifecycle.PageQueryLifecycle;
import ir.sinqro.enigma.lifecycle.ProjectionContext;
import ir.sinqro.enigma.lifecycle.ResultContext;
import ir.sinqro.enigma.model.PageResponse;
import ir.sinqro.enigma.model.QueryRequest;
import ir.sinqro.enigma.query.Filters;
import jakarta.persistence.Entity;
import jakarta.persistence.EntityManager;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Tuple;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.persistence.autoconfigure.EntityScan;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Configuration;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** The auto-configured executor with Spring's shared entity manager and transactions. */
@SpringBootTest(classes = QueryLifecycleExecutorIT.App.class, properties = {
        "spring.datasource.url=jdbc:h2:mem:lifecycle-executor;DB_CLOSE_DELAY=-1",
        "spring.jpa.hibernate.ddl-auto=create-drop", "spring.jpa.open-in-view=false",
        "spring.main.web-application-type=none"})
class QueryLifecycleExecutorIT {

    @Configuration
    @EnableAutoConfiguration
    @EntityScan(basePackageClasses = QueryLifecycleExecutorIT.class)
    static class App {
    }

    @Entity(name = "LifecycleNote")
    @Table(name = "lifecycle_note")
    static class Note {
        @Id
        Long id;
        String text;

        protected Note() {
        }

        Note(long id, String text) {
            this.id = id;
            this.text = text;
        }
    }

    /** Reports in which transaction the stages run. */
    static class Notes implements PageQueryLifecycle<String> {
        @Override
        public void filter(FilterContext filters) {
            filters.attributes().put("readOnly", TransactionSynchronizationManager.isCurrentTransactionReadOnly());
            filters.rename("content", "text");
        }

        @Override
        public void project(ProjectionContext query) {
            query.select(query.from(Note.class).get("text"));
        }

        @Override
        public String map(Tuple row) {
            return row.get(0, String.class);
        }

        @Override
        public PageResponse<String> respond(PageResponse<String> page, ResultContext context) {
            assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isTrue();
            List<String> content = page.result().stream()
                    .map(text -> text + "/" + context.attributes().get("readOnly")).toList();
            return new PageResponse<>(content, page.count(), page.page(), page.size(), page.totalPages());
        }
    }

    @Autowired
    QueryLifecycleExecutor executor;
    @Autowired
    EntityManager em;
    @Autowired
    TransactionTemplate transaction;

    @BeforeEach
    void fill() {
        transaction.executeWithoutResult(status -> {
            em.createQuery("delete from LifecycleNote").executeUpdate();
            em.persist(new Note(1, "a"));
            em.persist(new Note(2, "b"));
        });
    }

    @Test
    void runsInAReadOnlyTransactionOfItsOwn() {
        var page = executor.execute(QueryRequest.of(Filters.eq("content", "B")), new Notes());
        assertThat(page.result()).isEmpty();

        page = executor.execute(QueryRequest.of(Filters.eq("content", "b")), new Notes());
        assertThat(page.result()).containsExactly("b/true");
        assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse();
    }

    @Test
    void joinsTheTransactionOfTheCaller() {
        transaction.executeWithoutResult(status -> {
            em.persist(new Note(3, "c"));
            assertThat(executor.execute(null, new Notes()).result()).containsExactly("a/false", "b/false", "c/false");
            status.setRollbackOnly();
        });
        assertThat(executor.execute(null, new Notes()).count()).isEqualTo(2);
    }

    @Test
    void anExceptionOfAStageReachesTheCallerAndReleasesTheConnection() {
        for (int i = 0; i < 20; i++) { // more than the pool holds
            assertThatThrownBy(() -> executor.execute(null, new Notes() {
                @Override
                public String map(Tuple row) {
                    throw new IllegalStateException("no");
                }
            })).isInstanceOf(IllegalStateException.class).hasMessage("no");
        }
        assertThat(executor.execute(null, new Notes()).count()).isEqualTo(2);
    }
}
