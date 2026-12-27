package ir.sinqro.enigma.utils.response;

import org.springframework.data.domain.Page;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Default response shape: {@code result}, {@code currentPage}, {@code count}, {@code totalPages}, {@code size}. */
public class DefaultResponseUtils implements ResponseUtils {

    @Override
    public Map<String, Object> getResponsePageable(Page<?> page) {
        Map<String, Object> response = new HashMap<>();
        response.put("result", page.getContent());
        response.put("currentPage", page.getNumber());
        response.put("count", page.getTotalElements());
        response.put("totalPages", page.getTotalPages());
        response.put("size", page.getSize());
        return response;
    }

    @Override
    public Object getResponse(List<?> list) {
        return list;
    }
}
