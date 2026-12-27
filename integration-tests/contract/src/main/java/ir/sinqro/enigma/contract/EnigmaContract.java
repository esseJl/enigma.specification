package ir.sinqro.enigma.contract;

import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CompletableFuture;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * What both integrations must do. A sample application answers {@code POST /<resource>} with the
 * result of the query in the body; a {@code QueryRuleException} becomes status 400.
 */
public abstract class EnigmaContract {

    private static final HttpClient HTTP = HttpClient.newBuilder()
            .version(HttpClient.Version.HTTP_1_1).build();
    private static final JsonMapper JSON = JsonMapper.shared();

    /** For example {@code http://localhost:8080}. */
    protected abstract String baseUrl();

    // ------------------------------------------------------------------ mapping

    @Test
    void mapsColumnsNestedObjectsCollectionsAndIgnoredFields() {
        JsonNode book = single(post("books", filter("id", "EQ", 1)));
        assertThat(book.get("title").asString()).isEqualTo("Snow");
        assertThat(book.get("amount").decimalValue()).isEqualByComparingTo("30");
        assertThat(book.get("published").asString()).isEqualTo("2001-01-01");
        assertThat(book.get("available").asBoolean()).isTrue();
        assertThat(book.at("/publisher/name").asString()).isEqualTo("Nashr");
        assertThat(texts(book.get("categories"), "name")).containsExactly("Crime", "Fiction", "Nordic");
        assertThat(book.get("formats").valueStream().map(JsonNode::asString)).containsExactlyInAnyOrder("PAPER", "EBOOK");
        assertThat(book.get("recommendation").asString()).isEqualTo("ask a librarian");
    }

    @Test
    void missingAssociationsAreNullAndMissingElementsAreEmpty() {
        JsonNode book = single(post("books", filter("id", "EQ", 5)));
        assertThat(book.get("publisher").isNull()).isTrue();
        assertThat(book.get("categories").isEmpty()).isTrue();
        assertThat(book.get("formats").isEmpty()).isTrue();
    }

    @Test
    void loadsRecursiveDtosWithoutDisabledElements() {
        JsonNode fiction = single(post("categories", filter("name", "EQ", "Fiction")));
        assertThat(fiction.get("parentId").isNull()).isTrue();
        assertThat(texts(fiction.get("children"), "name")).containsExactly("Crime");
        assertThat(fiction.at("/children/0/parentId").asLong()).isEqualTo(1);
        assertThat(fiction.at("/children/0/children/0/name").asString()).isEqualTo("Nordic");
        assertThat(fiction.at("/children/0/children/0/children").isEmpty()).isTrue();
    }

    // ------------------------------------------------------------------ @IgnoreMapping and permissions

    @Test
    void ignoredDisabledAndUnknownFieldsCannotBeQueried() {
        assertThat(error("books", request(filter("recommendation", "EQ", "x"), "")))
                .contains("recommendation", "computed by the application");
        assertThat(error("books", request(null, "{\"field\":\"recommendation\",\"direction\":\"ASC\"}")))
                .contains("recommendation");
        assertThat(error("titles", request(filter("published", "EQ", "2001-01-01"), ""))).contains("not indexed");
        assertThat(error("books", request(filter("publisher.contract", "EQ", "x"), ""))).contains("confidential");
        assertThat(error("books", request(filter("price.currency", "EQ", "EUR"), ""))).contains("price.currency");
    }

    // ------------------------------------------------------------------ attributes that are not in the database

    @Test
    void filtersByExternalAttributes() {
        assertThat(ids(post("desk", filter("lent", "EQ", true)))).containsExactly(2, 4);
        assertThat(ids(post("desk", filter("lent", "EQ", false)))).containsExactly(1, 3, 5);
        assertThat(ids(post("desk", filter("demand", "NEQ", "high")))).containsExactly(1, 3, 4);
        assertThat(ids(post("desk", group("AND", filter("categories.name", "EQ", "Crime"),
                group("NOT", filter("lent", "EQ", true)))))).contains(1).doesNotContain(2, 4);
        assertThat(error("desk", request(filter("demand", "EQ", "none"), ""))).contains("demand");
        assertThat(error("books", request(filter("lent", "EQ", true), ""))).contains("lent");
    }

    @Test
    void sortsByExternalAttributes() {
        List<Integer> all = new ArrayList<>();
        for (int page = 0; page < 3; page++) {
            JsonNode response = post("desk", "{\"sort\":[{\"field\":\"lent\",\"direction\":\"DESC\"},"
                    + "{\"field\":\"demand\",\"direction\":\"DESC\"}],\"page\":{\"page\":" + page + ",\"size\":2}}");
            assertThat(response.get("count").asInt()).isEqualTo(5);
            all.addAll(ids(response));
        }
        assertThat(all).containsExactly(2, 4, 5, 1, 3);
    }

    // ------------------------------------------------------------------ operators

    @Test
    void comparisonOperators() {
        assertThat(ids(filter("title", "EQ", "Same"))).containsExactly(2, 3);
        assertThat(ids(filter("title", "NEQ", "Same"))).containsExactly(1, 4, 5);
        assertThat(ids(filter("amount", "GT", 20))).containsExactly(1, 4);
        assertThat(ids(filter("amount", "GTE", "20.00"))).containsExactly(1, 2, 4);
        assertThat(ids(filter("amount", "LT", 10))).containsExactly(5);
        assertThat(ids(filter("published", "LTE", "2002/01/01"))).containsExactly(1, 2, 3);
        assertThat(ids(filter("available", "EQ", "yes"))).containsExactly(1, 2, 4);
        assertThat(ids(predicate("published", "BETWEEN", "{\"type\":\"RANGE\",\"lower\":\"2002-01-01\",\"upper\":\"2010-12-31\"}")))
                .containsExactly(2, 3, 4);
        assertThat(ids(predicate("amount", "BETWEEN", "{\"type\":\"RANGE\",\"lower\":30}"))).containsExactly(1, 4);
        assertThat(ids(predicate("id", "IN", "{\"type\":\"MULTI\",\"values\":[1,\"3\"]}"))).containsExactly(1, 3);
        assertThat(ids(predicate("id", "not-in", "{\"type\":\"MULTI\",\"values\":[1,3]}"))).containsExactly(2, 4, 5);
        assertThat(ids(predicate("publisher.name", "IS_NULL", null))).containsExactly(3, 5);
        assertThat(ids(predicate("publisher.name", "IS_NOT_NULL", null))).containsExactly(1, 2, 4);
    }

    @Test
    void textOperators() {
        assertThat(ids(filter("title", "LIKE", "s%"))).containsExactly(1, 2, 3);
        assertThat(ids(filter("title", "NOT_LIKE", "S___"))).containsExactly(4, 5);
        assertThat(ids(filter("title", "CONTAINS", "ANT"))).containsExactly(4);
        assertThat(ids(filter("title", "CONTAINS", "0%"))).containsExactly(5);
        assertThat(ids(filter("title", "NOT_CONTAINS", "a"))).containsExactly(1, 5);
        assertThat(ids(filter("title", "STARTS_WITH", "qu"))).containsExactly(4);
        assertThat(ids(filter("title", "ENDS_WITH", "f_"))).containsExactly(5);
    }

    @Test
    void groupsOfFilters() {
        String same = filter("title", "EQ", "Same");
        String cheap = filter("amount", "LT", 15);
        assertThat(ids(group("AND", same, cheap))).containsExactly(3);
        assertThat(ids(group("OR", same, cheap))).containsExactly(2, 3, 5);
        assertThat(ids(group("NOT", group("OR", same, cheap)))).containsExactly(1, 4);
    }

    @Test
    void invalidRequestsAreRejected() {
        assertThat(error("books", request(filter("published", "EQ", "2023-02-30"), ""))).contains("published");
        assertThat(error("books", request(filter("id", "EQ", "abc"), ""))).contains("id");
        assertThat(error("books", request(filter("id", "CONTAINS", "1"), ""))).contains("String");
        String deep = filter("id", "EQ", 1);
        for (int i = 0; i < 40; i++) {
            deep = group("NOT", deep);
        }
        assertThat(error("books", request(deep, ""))).contains("depth");
    }

    // ------------------------------------------------------------------ collections

    @Test
    void filtersThroughCollectionsReturnEveryEntityOnce() {
        String any = predicate("categories.name", "IN", "{\"type\":\"MULTI\",\"values\":[\"Fiction\",\"Crime\",\"Science\"]}");
        assertThat(ids(any)).containsExactly(1, 2, 3, 4);
        assertThat(ids(filter("formats", "EQ", "paper"))).containsExactly(1, 2);

        JsonNode titles = post("titles", request(filter("categoryNames", "EQ", "Crime"),
                "{\"field\":\"title\",\"direction\":\"ASC\"}"));
        assertThat(texts(titles.get("result"), "title")).containsExactly("Same", "Same", "Snow");
        assertThat(titles.get("count").asInt()).isEqualTo(3);
    }

    @Test
    void sortsThroughCollections() {
        JsonNode page = post("books", request(predicate("categories", "IS_NOT_NULL", null),
                "{\"field\":\"categories.name\",\"direction\":\"DESC\"},{\"field\":\"amount\",\"direction\":\"ASC\"}"));
        // greatest category name: Science, Nordic, Fiction, Fiction
        assertThat(ids(page)).containsExactly(4, 1, 3, 2);
    }

    @Test
    void supportsCompositeIds() {
        JsonNode page = post("copies", request(predicate("labels.name", "IN",
                "{\"type\":\"MULTI\",\"values\":[\"Fiction\",\"Crime\",\"Science\"]}"),
                "{\"field\":\"labels.name\",\"direction\":\"DESC\"}"));
        assertThat(page.get("result").valueStream().map(n -> n.get("slot").asInt())).containsExactly(2, 1);
        assertThat(page.get("count").asInt()).isEqualTo(2);
    }

    // ------------------------------------------------------------------ pages

    @Test
    void pagesAreCompleteAndCounted() {
        List<Integer> all = new ArrayList<>();
        for (int i = 0; i < 3; i++) {
            JsonNode page = post("books", "{\"page\":{\"page\":" + i + ",\"size\":2}}");
            assertThat(page.get("count").asInt()).isEqualTo(5);
            assertThat(page.get("totalPages").asInt()).isEqualTo(3);
            all.addAll(ids(page));
        }
        assertThat(all).containsExactly(1, 2, 3, 4, 5);
    }

    @Test
    void offersTheMapShapedResponse() {
        JsonNode page = post("pageable", "{\"page\":{\"page\":1,\"size\":2}}");
        assertThat(page.get("currentPage").asInt()).isEqualTo(1);
        assertThat(page.get("count").asInt()).isEqualTo(5);
        assertThat(page.get("result").size()).isEqualTo(2);
    }

    @Test
    void queriesEntitiesDirectly() {
        JsonNode page = post("entities", request(filter("categories.name", "EQ", "Crime"),
                "{\"field\":\"price.amount\",\"direction\":\"ASC\"}"));
        assertThat(page.get("result").valueStream().map(JsonNode::asInt)).containsExactly(3, 2, 1);
    }

    // ------------------------------------------------------------------ grouping and internal filter

    @Test
    void groupsByHierarchy() {
        JsonNode page = post("grouped", request(null, "{\"field\":\"title\",\"direction\":\"ASC\"}"));
        // Fiction > Crime (2, 3 end there), Fiction > Crime > Nordic (1), Science > Physics (4), ungrouped (5)
        assertThat(ids(page)).containsExactly(2, 3, 1, 4, 5);
        assertThat(texts(page.at("/result/2/path"), "label")).containsExactly("Fiction", "Crime", "Nordic");
        assertThat(page.at("/result/4/path").isEmpty()).isTrue();
    }

    @Test
    void theInternalFilterAppliesToEveryRequest() {
        assertThat(ids(post("available", "{}"))).containsExactly(1, 2, 4);
        assertThat(ids(post("available", request(filter("title", "EQ", "Same"), "")))).containsExactly(2);
    }

    // ------------------------------------------------------------------ query lifecycles

    @Test
    void lifecyclesMapTuplesToDtosAndRespondAsTheyLike() {
        JsonNode report = post("publisher-statistics", "{}");
        assertThat(report.propertyNames()).containsExactlyInAnyOrder("publishers", "total", "more", "notApplied");
        assertThat(report.get("total").asInt()).isEqualTo(2);
        assertThat(report.get("more").asBoolean()).isFalse();
        // Nashr: Snow 30, Same 20, Quanta 50.50; without publisher: Same 10, 100% proof_ 5
        JsonNode nashr = report.at("/publishers/0");
        assertThat(nashr.get("publisher").asString()).isEqualTo("Nashr");
        assertThat(nashr.get("books").asInt()).isEqualTo(3);
        assertThat(nashr.get("revenue").decimalValue()).isEqualByComparingTo("100.5");
        assertThat(nashr.get("firstTitle").asString()).isEqualTo("Quanta");
        assertThat(report.at("/publishers/1/publisher").isNull()).isTrue();
        assertThat(report.at("/publishers/1/firstTitle").asString()).isEqualTo("100% proof_");
    }

    @Test
    void lifecyclesApplyFiltersOfRowsGroupsAndToManyAssociations() {
        assertThat(revenues(filter("name", "EQ", "Nashr"))).containsExactly("Nashr:3");
        assertThat(revenues(filter("books", "LT", 3))).containsExactly("null:2");
        // Any category matches, and a book counts once.
        assertThat(revenues(filter("category", "EQ", "Crime"))).containsExactly("Nashr:2", "null:1");
        assertThat(revenues(group("AND", filter("category", "EQ", "Crime"), filter("books", "GTE", 2))))
                .containsExactly("Nashr:2");
    }

    @Test
    void lifecyclesHandOverDisabledFilters() {
        JsonNode report = post("publisher-statistics", filter("minRevenue", "EQ", "50"));
        assertThat(texts(report.get("publishers"), "publisher")).containsExactly("Nashr");
        assertThat(report.get("notApplied").valueStream().map(JsonNode::asString)).containsExactly("minRevenue");
        assertThat(error("publisher-statistics", request(filter("minRevenue", "EQ", "x"), ""))).contains("minRevenue");
    }

    @Test
    void lifecyclesRejectFieldsThatAreNotPartOfTheQuery() {
        for (String field : List.of("p.contract", "publisher.contract", "title", "b.title", "unknown")) {
            assertThat(error("publisher-statistics", request(filter(field, "EQ", "x"), ""))).contains(field);
            assertThat(error("publisher-statistics",
                    request(null, "{\"field\":\"" + field + "\",\"direction\":\"ASC\"}"))).contains(field);
        }
        assertThat(error("category-statistics", request(filter("parent_id", "EQ", 1), ""))).contains("parent_id");
    }

    @Test
    void lifecyclesRunNativeSql() {
        JsonNode page = post("category-statistics", "{\"filter\":" + filter("books", "GT", 0)
                + ",\"sort\":[{\"field\":\"books\",\"direction\":\"DESC\"},{\"field\":\"name\",\"direction\":\"ASC\"}]"
                + ",\"page\":{\"page\":0,\"size\":3}}");
        // Crime 3, Fiction 3, Nordic 1, Physics 1, Science 1
        assertThat(texts(page.get("result"), "name")).containsExactly("Crime", "Fiction", "Nordic");
        assertThat(page.get("count").asInt()).isEqualTo(5);
        assertThat(page.at("/result/1/books").asInt()).isEqualTo(3);

        assertThat(post("category-statistics", group("AND", filter("currency", "EQ", "USD"), filter("books", "GT", 0)))
                .get("count").asInt()).isZero();
    }

    @Test
    void lifecyclesRunHql() {
        // Snow 3 categories; Same, Same and Quanta 2; 100% proof_ none
        JsonNode page = post("book-statistics", "{\"page\":{\"page\":0,\"size\":3}}");
        assertThat(ids(page)).containsExactly(1, 2, 3);
        assertThat(page.get("count").asInt()).isEqualTo(5);
        assertThat(page.at("/result/0/publisher").asString()).isEqualTo("Nashr");
        assertThat(page.at("/result/0/categories").asInt()).isEqualTo(3);
        assertThat(page.at("/result/2/publisher").isNull()).isTrue();

        assertThat(ids(post("book-statistics", request(group("AND", filter("categories", "GTE", 2),
                filter("category", "EQ", "Fiction")), "{\"field\":\"title\",\"direction\":\"DESC\"}"))))
                .containsExactly(1, 2, 3);
        assertThat(ids(post("book-statistics", filter("publishedAfter", "EQ", "2005-01-01")))).containsExactly(4, 5);
        assertThat(ids(post("book-statistics", filter("currency", "EQ", "USD' or '1'='1")))).isEmpty();
        assertThat(error("book-statistics", request(filter("p.contract", "EQ", "secret"), ""))).contains("p.contract");
        assertThat(error("book-statistics", request(filter("published", "EQ", "2001-01-01"), ""))).contains("published");
    }

    @Test
    void lifecyclesRunSetOperationsOfHql() {
        JsonNode page = post("names", "{\"filter\":" + filter("name", "CONTAINS", "n")
                + ",\"sort\":[{\"field\":\"name\",\"direction\":\"DESC\"}],\"page\":{\"page\":0,\"size\":3}}");
        // Science, Nordic, Nashr, Fiction
        assertThat(texts(page.get("result"), "name")).containsExactly("Science", "Nordic", "Nashr");
        assertThat(texts(page.get("result"), "kind")).containsExactly("category", "category", "publisher");
        assertThat(page.get("count").asInt()).isEqualTo(4);
        assertThat(error("names", request(filter("contract", "EQ", "secret"), ""))).contains("contract");
    }

    private List<String> revenues(String filter) {
        return post("publisher-statistics", filter).get("publishers").valueStream()
                .map(n -> (n.get("publisher").isNull() ? null : n.get("publisher").asString()) + ":"
                        + n.get("books").asInt()).toList();
    }

    // ------------------------------------------------------------------ concurrency

    @Test
    void lifecyclesDoNotShareStateBetweenRequests() {
        List<CompletableFuture<String>> pending = new ArrayList<>();
        List<String> expected = new ArrayList<>();
        for (int i = 0; i < 300; i++) {
            String body = switch (i % 3) {
                case 0 -> request(filter("minRevenue", "EQ", 1 + i % 200), "");
                case 1 -> request(filter("name", "EQ", "Nashr"), "");
                default -> request(filter("books", "EQ", 2), "");
            };
            // The revenue is 100.50 for the publisher and 15 for the rest.
            expected.add(switch (i % 3) {
                case 0 -> 1 + i % 200 <= 15 ? "Nashr,null" : 1 + i % 200 <= 100 ? "Nashr" : "";
                case 1 -> "Nashr";
                default -> "null";
            });
            pending.add(HTTP.sendAsync(httpRequest("publisher-statistics", body), HttpResponse.BodyHandlers.ofString())
                    .thenApply(r -> String.join(",", JSON.readTree(r.body()).get("publishers").valueStream()
                            .map(n -> String.valueOf(n.get("publisher").asString("null"))).toList())));
        }
        for (int i = 0; i < pending.size(); i++) {
            assertThat(pending.get(i).join()).as("request " + i).isEqualTo(expected.get(i));
        }
    }

    @Test
    void answersConcurrentRequestsIndependently() {
        List<CompletableFuture<List<Integer>>> pending = new ArrayList<>();
        for (int i = 0; i < 200; i++) {
            int id = i % 5 + 1;
            pending.add(HTTP.sendAsync(httpRequest("books", request(filter("id", "EQ", id), "")),
                    HttpResponse.BodyHandlers.ofString()).thenApply(r -> ids(JSON.readTree(r.body()))));
        }
        for (int i = 0; i < pending.size(); i++) {
            assertThat(pending.get(i).join()).isEqualTo(Collections.singletonList(i % 5 + 1));
        }
    }

    // ------------------------------------------------------------------ helpers

    private static String filter(String field, String operator, Object value) {
        return predicate(field, operator, "{\"type\":\"SINGLE\",\"value\":" + JSON.writeValueAsString(value) + "}");
    }

    private static String predicate(String field, String operator, String value) {
        return "{\"type\":\"PREDICATE\",\"field\":\"" + field + "\",\"operator\":\"" + operator + "\""
                + (value == null ? "" : ",\"value\":" + value) + "}";
    }

    private static String group(String operator, String... children) {
        return "{\"type\":\"GROUP\",\"operator\":\"" + operator + "\",\"children\":[" + String.join(",", children) + "]}";
    }

    private static String request(String filter, String sorts) {
        return "{\"filter\":" + filter + ",\"sort\":[" + sorts + "]}";
    }

    private List<Integer> ids(String filter) {
        return ids(post("books", filter));
    }

    private static List<Integer> ids(JsonNode page) {
        return page.get("result").valueStream().map(n -> n.get("id").asInt()).toList();
    }

    private static List<String> texts(JsonNode array, String field) {
        return array.valueStream().map(n -> n.get(field).asString()).toList();
    }

    private static JsonNode single(JsonNode page) {
        assertThat(page.get("result").size()).isEqualTo(1);
        return page.at("/result/0");
    }

    /** @param body a request, or just its filter */
    private JsonNode post(String resource, String body) {
        HttpResponse<String> response = send(resource, body.startsWith("{\"type\"") ? request(body, "") : body);
        assertThat(response.statusCode()).as(response.body()).isEqualTo(200);
        return JSON.readTree(response.body());
    }

    private String error(String resource, String body) {
        HttpResponse<String> response = send(resource, body);
        assertThat(response.statusCode()).as(response.body()).isEqualTo(400);
        return response.body();
    }

    private HttpResponse<String> send(String resource, String body) {
        try {
            return HTTP.send(httpRequest(resource, body), HttpResponse.BodyHandlers.ofString());
        } catch (IOException e) {
            throw new AssertionError(e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new AssertionError(e);
        }
    }

    private HttpRequest httpRequest(String resource, String body) {
        return HttpRequest.newBuilder(URI.create(baseUrl() + "/" + resource))
                .header("Content-Type", "application/json").POST(HttpRequest.BodyPublishers.ofString(body)).build();
    }
}
