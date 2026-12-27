package ir.sinqro.enigma.lifecycle;

import ir.sinqro.enigma.model.PageResponse;

/**
 * A {@link QueryLifecycle} that responds with a {@link PageResponse}.
 *
 * @param <D> type of one element of the result
 */
public interface PageQueryLifecycle<D> extends QueryLifecycle<D, PageResponse<D>> {

    @Override
    default PageResponse<D> respond(PageResponse<D> page, ResultContext context) {
        return page;
    }
}
