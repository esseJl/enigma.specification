package ir.sinqro.enigma.processor;

import ir.sinqro.enigma.exception.QueryRuleException;
import ir.sinqro.enigma.metadata.MetadataRegistry;
import ir.sinqro.enigma.metadata.TypeMetadata;
import ir.sinqro.enigma.model.FieldMeta;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static ir.sinqro.enigma.processor.Compilation.row;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class EnigmaProcessorTest {

    private static final String DOMAIN = """
            @Entity class Country { @Id Long id; String name; @DisableSpecificationQuery(reason = "internal") String code; }
            @Embeddable class Money { int amount; String currency; }
            @Entity class Address { @Id Long id; String city; @ManyToOne Country country; }
            @Entity class Person {
                @Id Long id; String name; int age; boolean isActive; byte[] photo; Money balance;
                @ManyToOne Address address;
                @OneToMany List<Address> others;
                transient String nickname;
                @Transient Integer score;
            }
            """;

    @TempDir
    Path dir;

    private Compilation compile(String dto) {
        return Compilation.of(dir, DOMAIN + dto);
    }

    private static void assertFails(Compilation compilation, String... fragments) {
        assertThat(compilation.success).isFalse();
        assertThat(compilation.errors).anySatisfy(e -> assertThat(e).contains(fragments));
    }

    // ------------------------------------------------------------------ @IgnoreMapping

    @Test
    void ignoredFieldsAreNeitherSelectedNorPopulatedNorQueryable() {
        TypeMetadata<?> dto = compile("""
                @DtoMapper(Person.class) class Dto {
                    Long id;
                    @IgnoreMapping String nickname = "kept";
                    @IgnoreMapping(reason = "computed later") Integer score;
                    @IgnoreMapping Thread anything;
                    @Override public String toString() { return id + " " + nickname + " " + score + " " + anything; }
                }""").metadata("Dto");

        assertThat(dto.columns()).extracting(TypeMetadata.Column::path).containsExactly("id");
        assertThat(dto.map(row(7L), Map.of())).hasToString("7 kept null null");
        MetadataRegistry registry = MetadataRegistry.of(List.of(dto));
        assertThatThrownBy(() -> registry.requireAllowed("nickname", dto.type(), "filter"))
                .isInstanceOf(QueryRuleException.class).hasMessageContaining("@IgnoreMapping");
        assertThatThrownBy(() -> registry.requireAllowed("score", dto.type(), "sorting"))
                .isInstanceOf(QueryRuleException.class).hasMessageContaining("computed later");
    }

    @Test
    void ignoredRecordComponentsReceiveTheDefaultOfTheirType() {
        TypeMetadata<?> dto = compile("""
                @DtoMapper(Person.class) record Dto(String name, @IgnoreMapping String nickname,
                    @IgnoreMapping int i, @IgnoreMapping boolean b, @IgnoreMapping char c, @IgnoreMapping long l,
                    @IgnoreMapping byte y, @IgnoreMapping short s, @IgnoreMapping double d, @IgnoreMapping float f) {}
                """).metadata("Dto");

        assertThat(dto.map(row("Ada"), Map.of()))
                .hasToString("Dto[name=Ada, nickname=null, i=0, b=false, c=\0, l=0, y=0, s=0, d=0.0, f=0.0]");
    }

    @Test
    void ignoredFieldsMayBeNestedObjectsOrCollectionsOfCollectionElements() {
        TypeMetadata<?> dto = compile("""
                record Other(String city, @IgnoreMapping Runnable callback, @IgnoreMapping Money price) {}
                @DtoMapper(Person.class) record Dto(Long id, @ProjectedCollection List<Other> others) {}
                """).metadata("Dto");

        Class<?> element = ((ir.sinqro.enigma.metadata.CollectionProjectionPlan.DtoElement)
                dto.collections().collections().get(0).element()).dtoClass();
        assertThat(dto.newElement(element, Map.of("city", "Rasht")))
                .hasToString("Other[city=Rasht, callback=null, price=null]");
    }

    @Test
    void anAccessorCanCarryTheAnnotation() {
        TypeMetadata<?> dto = compile("""
                @DtoMapper(Person.class) class Dto { Long id; String nickname;
                    @IgnoreMapping public String getNickname() { return nickname; } }""").metadata("Dto");
        assertThat(dto.columns()).hasSize(1);
        assertThat(dto.fields().get("nickname").disabled()).isTrue();
    }

    @Test
    void mappingATransientAttributeWithoutTheAnnotationIsAnError() {
        assertFails(compile("@DtoMapper(Person.class) record Dto(Long id, String nickname) {}"),
                "Dto.nickname", "Person.nickname is transient", "@IgnoreMapping");
        assertFails(compile("@DtoMapper(Person.class) record Dto(@Mapper(\"score\") Integer points) {}"),
                "Dto.points", "Person.score is transient", "@IgnoreMapping");
        assertFails(compile("""
                @Entity class Team { @Id Long id; @OneToMany List<Person> members; }
                record Member(String nickname) {}
                @DtoMapper(Team.class) record Dto(Long id, @ProjectedCollection List<Member> members) {}"""),
                "Member.nickname", "transient");
    }

    @Test
    void contradictoryAnnotationsAreRejected() {
        assertFails(compile("@DtoMapper(Person.class) record Dto(Long id, @IgnoreMapping @Mapper(\"name\") String n) {}"),
                "@IgnoreMapping cannot be combined with @Mapper");
        assertFails(compile("""
                @DtoMapper(Person.class) record Dto(Long id,
                    @IgnoreMapping @ProjectedCollection List<String> others) {}"""),
                "@IgnoreMapping cannot be combined with @ProjectedCollection");
    }

    // ------------------------------------------------------------------ columns

    @Test
    void mapsNestedObjectsAndLeavesThemNullWithoutAMatch() {
        TypeMetadata<?> dto = compile("""
                record CountryDto(String name) {}
                class AddressDto { String city; CountryDto country;
                    @Override public String toString() { return city + "/" + country; } }
                @DtoMapper(Person.class) record Dto(Long id, AddressDto address) {}""").metadata("Dto");

        assertThat(dto.columns()).extracting(TypeMetadata.Column::path)
                .containsExactly("id", "address.city", "address.country.name");
        assertThat(dto.map(row(1L, "Rasht", "Iran"), Map.of()))
                .hasToString("Dto[id=1, address=Rasht/CountryDto[name=Iran]]");
        assertThat(dto.map(row(1L, "Rasht", null), Map.of())).hasToString("Dto[id=1, address=Rasht/null]");
        assertThat(dto.map(row(1L, null, null), Map.of())).hasToString("Dto[id=1, address=null]");
    }

    @Test
    void pathsInsideARenamedNestedObjectFollowTheRename() {
        TypeMetadata<?> dto = compile("""
                class Place { String city; @Mapper("address.country.name") String absolute;
                              @Mapper("country.name") String relative; }
                @DtoMapper(Person.class) class Dto { Long id; @Mapper("address") Place home; }""").metadata("Dto");

        assertThat(dto.fields().get("home.city").entityPath()).isEqualTo("address.city");
        assertThat(dto.fields().get("home.absolute").entityPath()).isEqualTo("address.country.name");
        assertThat(dto.fields().get("home.relative").entityPath()).isEqualTo("address.country.name");
        assertThat(dto.columns()).hasSize(3);
    }

    @Test
    void twoFieldsMayReadTheSameAttribute() {
        TypeMetadata<?> dto = compile(
                "@DtoMapper(Person.class) record Dto(String name, @Mapper(\"name\") String label) {}").metadata("Dto");
        assertThat(dto.columns()).hasSize(1);
        assertThat(dto.map(row("Ada"), Map.of())).hasToString("Dto[name=Ada, label=Ada]");
    }

    @Test
    void selectsBinaryValuesEmbeddablesAndAssociationsAsTheyAre() {
        TypeMetadata<?> dto = compile(
                "@DtoMapper(Person.class) record Dto(byte[] photo, Money balance, Address address) {}").metadata("Dto");
        assertThat(dto.columns()).containsExactly(new TypeMetadata.Column("photo", false),
                new TypeMetadata.Column("balance", false), new TypeMetadata.Column("address", true));
        assertThat(dto.fields()).containsKeys("balance.amount", "address.city", "city");
    }

    @Test
    void primitivesAcceptWideningAndNull() {
        TypeMetadata<?> dto = compile("@DtoMapper(Person.class) record Dto(long age) {}").metadata("Dto");
        assertThat(dto.map(row(5), Map.of())).hasToString("Dto[age=5]");
        assertThat(dto.map(row((Object) null), Map.of())).hasToString("Dto[age=0]");
        assertThatThrownBy(() -> dto.map(row("5"), Map.of()))
                .isInstanceOf(QueryRuleException.class).hasMessageContaining("'age'");
    }

    @Test
    void inheritedFieldsAndTypeVariablesAreResolved() {
        TypeMetadata<?> dto = compile("""
                abstract class Base<I> { I id; }
                @DtoMapper(Person.class) class Dto extends Base<Long> { String name;
                    @Override public String toString() { return id + name; } }""").metadata("Dto");
        assertThat(dto.map(row(1L, "x"), Map.of())).hasToString("1x");
        assertThatThrownBy(() -> dto.map(row("1", "x"), Map.of())).isInstanceOf(QueryRuleException.class);
    }

    @Test
    void privateFieldsAreWrittenThroughTheirSetters() {
        TypeMetadata<?> dto = compile("""
                @DtoMapper(Person.class) class Dto { private Long id; private boolean isActive;
                    public void setId(Long id) { this.id = id; }
                    public void setActive(boolean a) { isActive = a; }
                    @Override public String toString() { return id + " " + isActive; } }""").metadata("Dto");
        assertThat(dto.map(row(1L, true), Map.of())).hasToString("1 true");
    }

    @Test
    void createsInstancesWithABuilderIfThereIsNoDefaultConstructor() {
        TypeMetadata<?> dto = compile("""
                @DtoMapper(Person.class) class Dto { Long id; Dto(Long id) {}
                    static Builder builder() { return new Builder(); }
                    static class Builder { Dto build() { return new Dto(null); } }
                    @Override public String toString() { return "" + id; } }""").metadata("Dto");
        assertThat(dto.map(row(3L), Map.of())).hasToString("3");
    }

    // ------------------------------------------------------------------ rejected DTOs

    @Test
    void reportsFieldsThatCannotBePopulated() {
        assertFails(compile("@DtoMapper(Person.class) class Dto { private Long id; }"), "Dto.id", "no setter");
        assertFails(compile("@DtoMapper(Person.class) class Dto { final Long id = null; }"), "Dto.id", "final");
        assertFails(compile("@DtoMapper(Person.class) class Dto { Long id; Dto(int x) {} }"), "no-argument constructor");
        assertFails(compile("@DtoMapper(Person.class) abstract class Dto { Long id; }"), "abstract");
        assertFails(compile("class O { @DtoMapper(Person.class) class Dto { Long id; } }"), "inner class");
        assertFails(compile("class O { @DtoMapper(Person.class) private static class Dto { Long id; } }"), "not accessible");
    }

    @Test
    void reportsTypesThatCannotMatch() {
        assertFails(compile("@DtoMapper(Person.class) record Dto(String id) {}"), "Dto.id", "String", "Long");
        assertFails(compile("interface Home {} @DtoMapper(Person.class) record Dto(Home address) {}"), "interface type");
        assertFails(compile("@DtoMapper(Person.class) class Dto { Long id; Dto address; }"), "refers back");
    }

    @Test
    void reportsUnsupportedCollections() {
        assertFails(compile("@DtoMapper(Person.class) record Dto(@ProjectedCollection HashSet<String> others) {}"),
                "Set, List or Collection");
        assertFails(compile("@DtoMapper(Person.class) record Dto(@ProjectedCollection String name) {}"),
                "Set, List or Collection");
        assertFails(compile("@DtoMapper(Person.class) record Dto(@ProjectedCollection List others) {}"), "element type");
        assertFails(compile("@DtoMapper(Person.class) record Dto(@ProjectedCollection(orderBy = \"x\") List<String> others) {}"),
                "orderBy is not supported");
        assertFails(compile("""
                record Place(String name) {}
                @DtoMapper(Person.class) record Dto(Long id, Place address, @ProjectedCollection List<Dto> others) {}"""),
                "nested object", "Dto.address");
        assertFails(compile("""
                class E { @IgnoreMapping String x; }
                @DtoMapper(Person.class) record Dto(@ProjectedCollection List<E> others) {}"""), "no mappable fields");
        assertFails(compile("@DtoMapper(Person.class) record Dto(Long id, @HierarchyPath String path) {}"), "List<HierarchyNode>");
    }

    @Test
    void aNestedObjectIsAllowedOnARootThatIsNoElement() {
        assertThat(compile("""
                record Place(String city) {}
                record Other(String city) {}
                @DtoMapper(Person.class) record Dto(Long id, Place address, @ProjectedCollection List<Other> others) {}""")
                .metadata("Dto").collections().hasCollections()).isTrue();
    }

    @Test
    void warnsAboutUnknownPathsAndPathsThroughCollections() {
        Compilation unknown = compile("@DtoMapper(Person.class) record Dto(Long id, String nmae) {}");
        assertThat(unknown.success).isTrue();
        assertThat(unknown.warnings).anySatisfy(w -> assertThat(w).contains("Dto.nmae", "no attribute 'nmae' on Person"));
        assertThat(compile("@DtoMapper(Person.class) record Dto(@Mapper(\"others.city\") String city) {}").warnings)
                .anySatisfy(w -> assertThat(w).contains("passes through a collection"));
    }

    @Test
    void gettersOnlyCountAsAttributesUnderPropertyAccess() {
        String property = """
                @Entity class Account { private Long key;
                    @Id public Long getId() { return key; } public void setId(Long id) { key = id; } }
                @DtoMapper(Account.class) record Dto(Long id) {}""";
        assertThat(compile(property).warnings).isEmpty();
        String field = """
                @Entity class Account { @Id Long id; boolean isPrimary; public boolean isPrimary() { return isPrimary; } }
                @DtoMapper(Account.class) record Dto(Long id, boolean primary) {}""";
        assertThat(compile(field).warnings).anySatisfy(w -> assertThat(w).contains("no attribute 'primary'"));
    }

    // ------------------------------------------------------------------ query permissions

    @Test
    void disablingIsInheritedFromTheEntityAndFromEnclosingFields() {
        TypeMetadata<?> dto = compile("""
                record Place(String city) {}
                @DtoMapper(Person.class) class Dto { Long id;
                    @DisableSpecificationQuery(reason = "private") Place address;
                    @Mapper("address.country.code") String code;
                    String name;
                    @DisableSpecificationQuery public String getName() { return name; } }""").metadata("Dto");
        Map<String, FieldMeta> fields = dto.fields();
        assertThat(fields.get("address.city").disableReason()).isEqualTo("private");
        assertThat(fields.get("city").disabled()).isTrue();
        assertThat(fields.get("code").disableReason()).isEqualTo("internal");
        assertThat(fields.get("name").disabled()).isTrue();
        assertThat(fields.get("id").disabled()).isFalse();
        assertThat(dto.columns()).hasSize(4); // disabled for queries, still returned
    }

    @Test
    void shortNamesAreOnlyAvailableWhileUnambiguous() {
        Map<String, FieldMeta> fields = compile("""
                record CountryDto(Long id, String name) {}
                record Place(String city, CountryDto country) {}
                @DtoMapper(Person.class) record Dto(Long id, Place address, @Mapper("name") String title) {}""")
                .metadata("Dto").fields();
        assertThat(fields.get("city").entityPath()).isEqualTo("address.city");
        assertThat(fields.get("id").entityPath()).isEqualTo("id");
        assertThat(fields.get("name").entityPath()).isEqualTo("address.country.name");
    }

    @Test
    void describesEntitiesWithoutTheirTransientAttributes() {
        TypeMetadata<?> person = compile("").metadata("Person");
        assertThat(person.projection()).isFalse();
        assertThat(person.fields()).containsKeys("name", "address.country.name", "others.city");
        assertThat(person.fields().get("nickname").disabled()).isTrue();
        assertThat(person.fields().get("score").disabled()).isTrue();
        assertThat(person.fields().get("address.country.code").disableReason()).isEqualTo("internal");
        assertThat(person.fields().get("others.city").throughCollection()).isTrue();
    }

    @Test
    void boundsTheFieldsOfADenselyConnectedModel() {
        StringBuilder entities = new StringBuilder();
        for (int i = 0; i < 12; i++) {
            entities.append("@Entity class E").append(i).append(" { @Id Long id; String name").append(i).append(";");
            for (int j = 0; j < 12; j++) {
                if (i != j) {
                    entities.append(" @ManyToOne E").append(j).append(" e").append(j).append(";");
                }
            }
            entities.append(" }\n");
        }
        TypeMetadata<?> e0 = compile(entities.toString()).metadata("E0");
        assertThat(e0.fields()).hasSizeBetween(100, Analyzer.MAX_FIELDS * 2).containsKey("e1.e2.name2");
    }

    // ------------------------------------------------------------------ build integration

    @Test
    void entitiesCanBeSkipped() {
        Compilation compilation = Compilation.of(dir, DOMAIN + "@DtoMapper(Person.class) record Dto(Long id) {}",
                "-Aenigma.entities=false");
        assertThat(compilation.services()).containsExactly("test.Dto_EnigmaMetadata");
    }

    @Test
    void incrementalCompilationKeepsLiveServicesAndDropsStaleOnes() throws Exception {
        compile("@DtoMapper(Person.class) record First(Long id) {} @DtoMapper(Person.class) record Gone(Long id) {}");
        try (var files = Files.list(dir.resolve("test"))) {
            for (Path file : files.filter(f -> f.getFileName().toString().startsWith("Gone")).toList()) {
                Files.delete(file);
            }
        }
        Compilation second = Compilation.of(dir, "@DtoMapper(Person.class) record Second(Long id) {}");
        assertThat(second.services()).contains("test.First_EnigmaMetadata", "test.Second_EnigmaMetadata",
                "test.Person_EnigmaMetadata").doesNotContain("test.Gone_EnigmaMetadata");
    }

    @Test
    void aStaleServiceDoesNotPreventStartup() throws Exception {
        Compilation compilation = compile("@DtoMapper(Person.class) record Dto(Long id) {}");
        Path services = dir.resolve("META-INF/services/" + TypeMetadata.class.getName());
        Files.writeString(services, "test.Missing_EnigmaMetadata\n" + Files.readString(services));
        assertThat(compilation.metadata("Dto")).isNotNull();
    }

    @Test
    void missingMetadataIsExplained() {
        assertThatThrownBy(() -> MetadataRegistry.of(List.of()).require(String.class))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("enigma-processor");
    }
}
