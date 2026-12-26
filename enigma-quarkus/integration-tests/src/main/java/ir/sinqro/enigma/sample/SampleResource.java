package ir.sinqro.enigma.sample;

import ir.sinqro.enigma.contract.Dtos.BookDto;
import ir.sinqro.enigma.contract.Dtos.CategoryDto;
import ir.sinqro.enigma.contract.Dtos.CopyDto;
import ir.sinqro.enigma.contract.Dtos.GroupedBookDto;
import ir.sinqro.enigma.contract.Dtos.TitleDto;
import ir.sinqro.enigma.contract.Library.Book;
import ir.sinqro.enigma.exception.QueryRuleException;
import ir.sinqro.enigma.model.PageResponse;
import ir.sinqro.enigma.model.QueryRequest;
import jakarta.ws.rs.POST;
import jakarta.ws.rs.Path;
import org.jboss.resteasy.reactive.RestResponse;
import org.jboss.resteasy.reactive.server.ServerExceptionMapper;

import java.util.Map;

@Path("/")
public class SampleResource {

    private final Services.BookService books;
    private final Services.AvailableBookService available;
    private final Services.GroupedBookService grouped;
    private final Services.CategoryService categories;
    private final Services.CopyService copies;

    SampleResource(Services.BookService books, Services.AvailableBookService available,
                   Services.GroupedBookService grouped, Services.CategoryService categories,
                   Services.CopyService copies) {
        this.books = books;
        this.available = available;
        this.grouped = grouped;
        this.categories = categories;
        this.copies = copies;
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

    @ServerExceptionMapper
    public RestResponse<Map<String, String>> rejected(QueryRuleException e) {
        return RestResponse.status(RestResponse.Status.BAD_REQUEST, Map.of("error", e.getMessage()));
    }
}
