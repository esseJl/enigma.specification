package ir.sinqro.enigma.quarkus;

import ir.sinqro.enigma.model.PageResponse;

import java.util.List;
import java.util.Map;

/** Shape of the responses of {@link QueryService#queryPageable}. Declare a bean of this type to change it. */
public interface ResponseUtils {

    Map<String, Object> getResponsePageable(PageResponse<?> page);

    Object getResponse(List<?> list);
}
