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
import ir.sinqro.enigma.quarkus.QueryLifecycleExecutor;
import jakarta.ws.rs.POST;
import jakarta.ws.rs.Path;
import org.jboss.resteasy.reactive.RestResponse;
import org.jboss.resteasy.reactive.server.ServerExceptionMapper;

import java.util.Map;

@Path("/")
public class SampleResource {

    private final Services.BookService books;
    private final Services.AvailableBookService available;
    private final Services.DeskService desk;
    private final Services.GroupedBookService grouped;
    private final Services.CategoryService categories;
    private final Services.CopyService copies;
    private final QueryLifecycleExecutor executor;

    SampleResource(Services.BookService books, Services.AvailableBookService available, Services.DeskService desk,
                   Services.GroupedBookService grouped, Services.CategoryService categories,
                   Services.CopyService copies, QueryLifecycleExecutor executor) {
        this.books = books;
        this.available = available;
        this.desk = desk;
        this.grouped = grouped;
        this.categories = categories;
        this.copies = copies;
        this.executor = executor;
    }

    @POST
    @Path("books")
    public PageResponse<BookDto> books(QueryRequest request) {
        return books.query(request);
    }

    @POST
    @Path("titles")
    public PageResponse<TitleDto> titles(QueryRequest request) {
        return books.queryAs(request, TitleDto.class);
    }

    @POST
    @Path("pageable")
    public Map<String, Object> pageable(QueryRequest request) {
        return books.queryPageable(request);
    }

    @POST
    @Path("entities")
    public PageResponse<Long> entities(QueryRequest request) {
        PageResponse<Book> page = books.queryAs(request, Book.class);
        return new PageResponse<>(page.result().stream().map(b -> b.id).toList(), page.count(), page.page(),
                page.size(), page.totalPages());
    }

    @POST
    @Path("available")
    public PageResponse<BookDto> available(QueryRequest request) {
        return available.query(request);
    }

    @POST
    @Path("desk")
    public PageResponse<BookDto> desk(QueryRequest request) {
        return desk.query(request);
    }

    @POST
    @Path("grouped")
    public PageResponse<GroupedBookDto> grouped(QueryRequest request) {
        return grouped.query(request);
    }

    @POST
    @Path("categories")
    public PageResponse<CategoryDto> categories(QueryRequest request) {
        return categories.query(request);
    }

    @POST
    @Path("copies")
    public PageResponse<CopyDto> copies(QueryRequest request) {
        return copies.query(request);
    }

    @POST
    @Path("publisher-statistics")
    public StatsReport publisherStatistics(QueryRequest request) {
        return executor.execute(request, new Lifecycles.PublisherStatistics());
    }

    @POST
    @Path("category-statistics")
    public PageResponse<CategoryStats> categoryStatistics(QueryRequest request) {
        return executor.execute(request, new Lifecycles.CategoryStatistics());
    }

    @POST
    @Path("book-statistics")
    public PageResponse<BookStats> bookStatistics(QueryRequest request) {
        return executor.execute(request, new Lifecycles.BookStatistics());
    }

    @POST
    @Path("names")
    public PageResponse<NamedThing> names(QueryRequest request) {
        return executor.execute(request, new Lifecycles.Names());
    }

    @ServerExceptionMapper
    public RestResponse<Map<String, String>> rejected(QueryRuleException e) {
        return RestResponse.status(RestResponse.Status.BAD_REQUEST, Map.of("error", e.getMessage()));
    }
}
