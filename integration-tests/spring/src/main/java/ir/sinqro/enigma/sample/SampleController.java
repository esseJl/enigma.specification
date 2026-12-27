package ir.sinqro.enigma.sample;

import ir.sinqro.enigma.contract.Dtos.BookDto;
import ir.sinqro.enigma.contract.Dtos.BookStats;
import ir.sinqro.enigma.contract.Dtos.CategoryDto;
import ir.sinqro.enigma.contract.Dtos.CategoryStats;
import ir.sinqro.enigma.contract.Dtos.CopyDto;
import ir.sinqro.enigma.contract.Dtos.GroupedBookDto;
import ir.sinqro.enigma.contract.Dtos.NamedThing;
import ir.sinqro.enigma.contract.Dtos.StatsReport;
import ir.sinqro.enigma.contract.Dtos.TitleDto;
import ir.sinqro.enigma.contract.Library.Book;
import ir.sinqro.enigma.contract.Lifecycles;
import ir.sinqro.enigma.exception.QueryRuleException;
import ir.sinqro.enigma.model.PageResponse;
import ir.sinqro.enigma.model.QueryRequest;
import ir.sinqro.enigma.service.QueryLifecycleExecutor;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

@RestController
class SampleController {

    private final SampleApplication.BookService books;
    private final SampleApplication.AvailableBookService available;
    private final SampleApplication.DeskService desk;
    private final SampleApplication.GroupedBookService grouped;
    private final SampleApplication.CategoryService categories;
    private final SampleApplication.CopyService copies;
    private final QueryLifecycleExecutor executor;

    SampleController(SampleApplication.BookService books, SampleApplication.AvailableBookService available, SampleApplication.DeskService desk,
                     SampleApplication.GroupedBookService grouped, SampleApplication.CategoryService categories,
                     SampleApplication.CopyService copies, QueryLifecycleExecutor executor) {
        this.books = books;
        this.available = available;
        this.desk = desk;
        this.grouped = grouped;
        this.categories = categories;
        this.copies = copies;
        this.executor = executor;
    }

    @PostMapping("/books")
    PageResponse<BookDto> books(@RequestBody QueryRequest request) {
        return books.query(request);
    }

    @PostMapping("/titles")
    PageResponse<TitleDto> titles(@RequestBody QueryRequest request) {
        return books.queryAs(request, TitleDto.class);
    }

    @PostMapping("/pageable")
    Map<String, Object> pageable(@RequestBody QueryRequest request) {
        return books.queryPageable(request);
    }

    @PostMapping("/entities")
    PageResponse<Long> entities(@RequestBody QueryRequest request) {
        PageResponse<Book> page = books.queryAs(request, Book.class);
        return new PageResponse<>(page.result().stream().map(b -> b.id).toList(), page.count(), page.page(),
                page.size(), page.totalPages());
    }

    @PostMapping("/available")
    PageResponse<BookDto> available(@RequestBody QueryRequest request) {
        return available.query(request);
    }

    @PostMapping("/desk")
    PageResponse<BookDto> desk(@RequestBody QueryRequest request) {
        return desk.query(request);
    }

    @PostMapping("/grouped")
    PageResponse<GroupedBookDto> grouped(@RequestBody QueryRequest request) {
        return grouped.query(request);
    }

    @PostMapping("/categories")
    PageResponse<CategoryDto> categories(@RequestBody QueryRequest request) {
        return categories.query(request);
    }

    @PostMapping("/copies")
    PageResponse<CopyDto> copies(@RequestBody QueryRequest request) {
        return copies.query(request);
    }

    @PostMapping("/publisher-statistics")
    StatsReport publisherStatistics(@RequestBody QueryRequest request) {
        return executor.execute(request, new Lifecycles.PublisherStatistics());
    }

    @PostMapping("/category-statistics")
    PageResponse<CategoryStats> categoryStatistics(@RequestBody QueryRequest request) {
        return executor.execute(request, new Lifecycles.CategoryStatistics());
    }

    @PostMapping("/book-statistics")
    PageResponse<BookStats> bookStatistics(@RequestBody QueryRequest request) {
        return executor.execute(request, new Lifecycles.BookStatistics());
    }

    @PostMapping("/names")
    PageResponse<NamedThing> names(@RequestBody QueryRequest request) {
        return executor.execute(request, new Lifecycles.Names());
    }

    @ExceptionHandler
    @ResponseStatus(HttpStatus.BAD_REQUEST)
    Map<String, String> rejected(QueryRuleException e) {
        return Map.of("error", e.getMessage());
    }
}
