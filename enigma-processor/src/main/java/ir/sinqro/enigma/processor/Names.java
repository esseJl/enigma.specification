package ir.sinqro.enigma.processor;

/** Fully qualified names the processor works with; it has no dependency on the classes themselves. */
final class Names {

    static final String DTO_MAPPER = "ir.sinqro.enigma.annotation.DtoMapper";
    static final String MAPPER = "ir.sinqro.enigma.annotation.Mapper";
    static final String IGNORE = "ir.sinqro.enigma.annotation.IgnoreMapping";
    static final String DISABLE = "ir.sinqro.enigma.annotation.DisableSpecificationQuery";
    static final String COLLECTION = "ir.sinqro.enigma.annotation.ProjectedCollection";
    static final String HIERARCHY = "ir.sinqro.enigma.annotation.HierarchyPath";

    static final String ENTITY = "jakarta.persistence.Entity";
    static final String TRANSIENT = "jakarta.persistence.Transient";

    static final String TYPE_METADATA = "ir.sinqro.enigma.metadata.TypeMetadata";
    static final String SUFFIX = "_EnigmaMetadata";

    private Names() {
    }
}
