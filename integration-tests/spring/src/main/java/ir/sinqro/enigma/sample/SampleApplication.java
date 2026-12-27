package ir.sinqro.enigma.sample;

import ir.sinqro.enigma.contract.Desk;
import ir.sinqro.enigma.contract.Dtos.BookDto;
import ir.sinqro.enigma.contract.Dtos.CategoryDto;
import ir.sinqro.enigma.contract.Dtos.CopyDto;
import ir.sinqro.enigma.contract.Dtos.GroupedBookDto;
import ir.sinqro.enigma.contract.Library;
import ir.sinqro.enigma.contract.Library.Book;
import ir.sinqro.enigma.contract.Library.Category;
import ir.sinqro.enigma.contract.Library.Copy;
import ir.sinqro.enigma.contract.Library.CopyId;
import ir.sinqro.enigma.contract.SampleData;
import ir.sinqro.enigma.external.ExternalAttribute;
import ir.sinqro.enigma.grouping.HierarchyGrouping;
import ir.sinqro.enigma.model.QueryRequest;
import ir.sinqro.enigma.query.Filters;
import ir.sinqro.enigma.repository.GenericRepository;
import ir.sinqro.enigma.service.QueryService;
import jakarta.persistence.EntityManager;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.persistence.autoconfigure.EntityScan;
import org.springframework.context.annotation.Bean;
import org.springframework.data.jpa.repository.config.EnableJpaRepositories;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.Collection;

@SpringBootApplication
@EntityScan(basePackageClasses = Library.class)
@EnableJpaRepositories(considerNestedRepositories = true)
public class SampleApplication {

    public static void main(String[] args) {
        SpringApplication.run(SampleApplication.class, args);
    }

    @Bean
    ApplicationRunner sampleData(EntityManager em, TransactionTemplate transaction) {
        return args -> transaction.executeWithoutResult(status -> SampleData.load(em));
    }

    public interface BookRepository extends GenericRepository<Book, Long> {
    }

    public interface CategoryRepository extends GenericRepository<Category, Long> {
    }

    public interface CopyRepository extends GenericRepository<Copy, CopyId> {
    }

    @Service
    public static class BookService extends QueryService<Book, Long, BookDto> {
        BookService(BookRepository repository) {
            super(repository, BookDto.class);
        }
    }

    @Service
    public static class AvailableBookService extends QueryService<Book, Long, BookDto> {
        AvailableBookService(BookRepository repository) {
            super(repository, BookDto.class);
        }

        @Override
        protected QueryRequest internalFilter() {
            return QueryRequest.of(Filters.eq("available", true));
        }
    }

    @Service
    public static class DeskService extends QueryService<Book, Long, BookDto> {
        DeskService(BookRepository repository) {
            super(repository, BookDto.class);
        }

        @Override
        protected Collection<ExternalAttribute<?>> externalAttributes() {
            return Desk.attributes();
        }
    }

    @Service
    public static class GroupedBookService extends QueryService<Book, Long, GroupedBookDto> {
        GroupedBookService(BookRepository repository) {
            super(repository, GroupedBookDto.class);
        }

        @Override
        protected HierarchyGrouping grouping() {
            return HierarchyGrouping.of("categories", 3);
        }
    }

    @Service
    public static class CategoryService extends QueryService<Category, Long, CategoryDto> {
        CategoryService(CategoryRepository repository) {
            super(repository, CategoryDto.class);
        }
    }

    @Service
    public static class CopyService extends QueryService<Copy, CopyId, CopyDto> {
        CopyService(CopyRepository repository) {
            super(repository, CopyDto.class);
        }
    }
}
