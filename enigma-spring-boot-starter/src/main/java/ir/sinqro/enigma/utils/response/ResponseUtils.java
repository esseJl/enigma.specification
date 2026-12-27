package ir.sinqro.enigma.utils.response;

import org.springframework.data.domain.Page;

import java.util.List;
import java.util.Map;

/** Shape of the responses of {@code QueryService#queryPageable}. Declare a bean of this type to change it. */
public interface ResponseUtils {

    Map<String, Object> getResponsePageable(Page<?> page);

    Object getResponse(List<?> list);
}
