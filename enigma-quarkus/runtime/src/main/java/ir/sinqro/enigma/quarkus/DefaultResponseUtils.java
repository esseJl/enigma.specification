package ir.sinqro.enigma.quarkus;

import io.quarkus.arc.DefaultBean;
import ir.sinqro.enigma.model.PageResponse;
import jakarta.inject.Singleton;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Default response shape: {@code result}, {@code currentPage}, {@code count}, {@code totalPages}, {@code size}. */
@Singleton
@DefaultBean
public class DefaultResponseUtils implements ResponseUtils {

    @Override
    public Map<String, Object> getResponsePageable(PageResponse<?> page) {
        Map<String, Object> response = new HashMap<>();
        response.put("result", page.result());
        response.put("currentPage", page.page());
        response.put("count", page.count());
        response.put("totalPages", page.totalPages());
        response.put("size", page.size());
        return response;
    }

    @Override
    public Object getResponse(List<?> list) {
        return list;
    }
}
