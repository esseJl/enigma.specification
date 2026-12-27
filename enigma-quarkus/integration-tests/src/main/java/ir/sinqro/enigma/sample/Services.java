package ir.sinqro.enigma.sample;

import io.quarkus.runtime.StartupEvent;
import ir.sinqro.enigma.contract.Desk;
import ir.sinqro.enigma.contract.Dtos.BookDto;
import ir.sinqro.enigma.contract.Dtos.CategoryDto;
import ir.sinqro.enigma.contract.Dtos.CopyDto;
import ir.sinqro.enigma.contract.Dtos.GroupedBookDto;
import ir.sinqro.enigma.contract.Library.Book;
import ir.sinqro.enigma.contract.Library.Category;
import ir.sinqro.enigma.contract.Library.Copy;
import ir.sinqro.enigma.contract.Library.CopyId;
import ir.sinqro.enigma.contract.SampleData;
import ir.sinqro.enigma.external.ExternalAttribute;
import ir.sinqro.enigma.grouping.HierarchyGrouping;
import ir.sinqro.enigma.model.QueryRequest;
import ir.sinqro.enigma.quarkus.QueryService;
import ir.sinqro.enigma.query.Filters;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.event.Observes;
import jakarta.persistence.EntityManager;
import jakarta.transaction.Transactional;

import java.util.Collection;

final class Services {

    private Services() {
    }

    @ApplicationScoped
    static class Startup {
        @Transactional
        void load(@Observes StartupEvent event, EntityManager em) {
            SampleData.load(em);
        }
    }

    @ApplicationScoped
    static class BookService extends QueryService<Book, Long, BookDto> {
        BookService() {
            super(BookDto.class);
        }
    }

    @ApplicationScoped
    static class AvailableBookService extends QueryService<Book, Long, BookDto> {
        AvailableBookService() {
            super(BookDto.class);
        }

        @Override
        protected QueryRequest internalFilter() {
            return QueryRequest.of(Filters.eq("available", true));
        }
    }

    @ApplicationScoped
    static class DeskService extends QueryService<Book, Long, BookDto> {
        DeskService() {
            super(BookDto.class);
        }

        @Override
        protected Collection<ExternalAttribute<?>> externalAttributes() {
            return Desk.attributes();
        }
    }

    @ApplicationScoped
    static class GroupedBookService extends QueryService<Book, Long, GroupedBookDto> {
        GroupedBookService() {
            super(GroupedBookDto.class);
        }

        @Override
        protected HierarchyGrouping grouping() {
            return HierarchyGrouping.of("categories", 3);
        }
    }

    @ApplicationScoped
    static class CategoryService extends QueryService<Category, Long, CategoryDto> {
        CategoryService() {
            super(CategoryDto.class);
        }
    }

    @ApplicationScoped
    static class CopyService extends QueryService<Copy, CopyId, CopyDto> {
        CopyService() {
            super(CopyDto.class);
        }
    }
}
