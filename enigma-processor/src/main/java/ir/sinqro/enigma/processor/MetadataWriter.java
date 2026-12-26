package ir.sinqro.enigma.processor;

import ir.sinqro.enigma.processor.Model.DtoObject;
import ir.sinqro.enigma.processor.Model.Member;
import ir.sinqro.enigma.processor.Model.Source;

import javax.lang.model.element.TypeElement;

import javax.lang.model.type.TypeMirror;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

/** Writes the source of one {@code TypeMetadata} implementation. */
final class MetadataWriter {

    /** Entries per method; a method body is limited to 64 KB of byte code. */
    private static final int CHUNK = 200;

    private static final String META = "ir.sinqro.enigma.metadata.";
    private static final String PLAN = META + "CollectionProjectionPlan";
    private static final String MAP = "java.util.Map<java.lang.String, java.lang.Object>";

    private final TypeModel model;
    private final Model m;
    private final Construction construction;
    private final StringBuilder out = new StringBuilder(4096);
    /** Methods that create nested objects and elements, written after the interface methods. */
    private final List<String> helpers = new ArrayList<>();

    MetadataWriter(TypeModel model, Model m) {
        this.model = model;
        this.m = m;
        this.construction = new Construction(model, model.packageOf(m.type));
    }

    static String simpleName(TypeModel model, TypeElement type) {
        String pkg = model.packageOf(type).getQualifiedName().toString();
        String name = type.getQualifiedName().toString();
        return (pkg.isEmpty() ? name : name.substring(pkg.length() + 1)).replace('.', '_') + Names.SUFFIX;
    }

    static String qualifiedName(TypeModel model, TypeElement type) {
        String pkg = model.packageOf(type).getQualifiedName().toString();
        return (pkg.isEmpty() ? "" : pkg + ".") + simpleName(model, type);
    }

    String write(boolean generatedAnnotation) {
        String type = m.type.getQualifiedName().toString();
        String pkg = model.packageOf(m.type).getQualifiedName().toString();
        if (!pkg.isEmpty()) {
            line("package " + pkg + ";");
            line("");
        }
        line("/** Enigma metadata of {@link " + type + "}. */");
        if (generatedAnnotation) {
            line("@javax.annotation.processing.Generated(\"" + EnigmaProcessor.class.getName() + "\")");
        }
        line("@java.lang.SuppressWarnings({\"unchecked\", \"rawtypes\", \"cast\", \"deprecation\", \"removal\"})");
        line("public final class " + simpleName(model, m.type) + " implements " + Names.TYPE_METADATA
                + "<" + type + "> {");
        method("java.lang.Class<" + type + "> type()", "return " + type + ".class;");
        method("java.lang.Class<?> entityType()", "return " + m.entity.getQualifiedName() + ".class;");
        method("boolean projection()", "return " + m.projection + ";");
        method("java.util.Map<java.lang.String, ir.sinqro.enigma.model.FieldMeta> fields()", "return Fields.TABLE;");
        if (m.projection) {
            projectionMethods(type);
        }
        fieldTable();
        if (m.projection) {
            columns();
            if (!m.collections.isEmpty()) {
                plan();
            }
            helpers.forEach(this::line);
        }
        line("}");
        return out.toString();
    }

    private void projectionMethods(String type) {
        method("java.util.List<" + Names.TYPE_METADATA + ".Column> columns()", "return Columns.LIST;");
        if (!m.collections.isEmpty()) {
            method(PLAN + " collections()", "return Collections.PLAN;");
        }
        if (!m.hierarchyFields.isEmpty()) {
            method("java.util.List<java.lang.String> hierarchyPathFields()",
                    "return Columns.HIERARCHY;");
        }
        method(type + " map(jakarta.persistence.Tuple row, " + MAP + " extras)", body(m.root, ""));
        if (!m.elements.isEmpty()) {
            StringBuilder body = new StringBuilder();
            int i = 0;
            for (Model.Element element : m.elements.values()) {
                String name = element.type().getQualifiedName().toString();
                body.append("if (elementType == ").append(name).append(".class) {\n            return element")
                        .append(i).append("(values);\n        }\n        ");
                helpers.add("\n    private static " + name + " element" + i + "(" + MAP + " values) {\n        "
                        + elementBody(element) + "\n    }");
                i++;
            }
            body.append("throw new java.lang.IllegalArgumentException(elementType.getName());");
            method("java.lang.Object newElement(java.lang.Class<?> elementType, " + MAP + " values)", body.toString());
        }
    }

    // ------------------------------------------------------------------ creating DTOs

    private String body(DtoObject object, String prefix) {
        return create(object.type(), object.members().stream().map(Member::property).toList(), p -> {
            for (Member member : object.members()) {
                if (member.property() == p) {
                    return value(member, prefix);
                }
            }
            return null;
        }, p -> object.members().stream().anyMatch(x -> x.property() == p && x.source() == Source.HIERARCHY));
    }

    private String elementBody(Model.Element element) {
        Map<String, String> values = new HashMap<>();
        for (Model.Scalar scalar : element.scalars()) {
            Property p = scalar.property();
            values.put(p.name(), read("values.get(" + string(p.name()) + ")", p, p.name()));
        }
        for (Model.Collection nested : element.nested()) {
            Property p = nested.property();
            values.put(p.name(), read("values.get(" + string(p.name()) + ")", p, p.name()));
        }
        return create(element.type(), model.properties(element.type().asType()), p -> values.get(p.name()), p -> false);
    }

    /**
     * @param value    expression for a property, {@code null} to leave it alone
     * @param optional whether a property is only assigned if {@code extras} has a value for it
     */
    private String create(TypeElement type, List<Property> properties, Function<Property, String> value,
                          java.util.function.Predicate<Property> optional) {
        StringBuilder body = new StringBuilder();
        String name = type.getQualifiedName().toString();
        if (Construction.isRecord(type)) {
            body.append("return new ").append(name).append("(");
            for (int i = 0; i < properties.size(); i++) {
                String expression = value.apply(properties.get(i));
                body.append(i == 0 ? "" : ",").append("\n                ")
                        .append(expression != null ? expression : defaultValue(properties.get(i).type()));
            }
            return body.append(");").toString();
        }
        body.append(name).append(" dto = ").append(construction.newInstance(type)).append(";");
        for (Property p : properties) {
            String expression = value.apply(p);
            if (expression == null) {
                continue;
            }
            String assignment = construction.assign("dto", type, p, expression);
            if (optional.test(p)) {
                assignment = "if (extras.containsKey(" + string(p.name()) + ")) {\n            " + assignment
                        + "\n        }";
            }
            body.append("\n        ").append(assignment);
        }
        return body.append("\n        return dto;").toString();
    }

    private String value(Member member, String prefix) {
        Property p = member.property();
        String field = prefix + p.name();
        return switch (member.source()) {
            case COLUMN -> read("row.get(" + member.column() + ")", p, field);
            case COLLECTION, HIERARCHY -> read("extras.get(" + string(p.name()) + ")", p, field);
            case NESTED -> nested(member.nested(), field + ".");
            case UNSET -> null;
        };
    }

    /** A nested object is {@code null} if all of its columns are, as after a join without a match. */
    private String nested(DtoObject object, String prefix) {
        int index = helpers.size();
        helpers.add(null); // reserve the name before descending
        List<Integer> columns = new ArrayList<>();
        columnsOf(object, columns);
        StringBuilder condition = new StringBuilder();
        for (int column : columns) {
            condition.append(condition.isEmpty() ? "" : "\n                && ")
                    .append("row.get(").append(column).append(") == null");
        }
        helpers.set(index, "\n    private static " + object.type().getQualifiedName() + " nested" + index
                + "(jakarta.persistence.Tuple row) {\n        if (" + condition
                + ") {\n            return null;\n        }\n        " + body(object, prefix) + "\n    }");
        return "nested" + index + "(row)";
    }

    private static void columnsOf(DtoObject object, List<Integer> columns) {
        for (Member member : object.members()) {
            if (member.source() == Source.COLUMN && !columns.contains(member.column())) {
                columns.add(member.column());
            } else if (member.source() == Source.NESTED) {
                columnsOf(member.nested(), columns);
            }
        }
    }

    private String read(String expression, Property p, String field) {
        TypeMirror type = p.type();
        if (type.getKind().isPrimitive()) {
            return META + "Values.to" + TypeModel.capitalize(model.render(type)) + "(" + expression + ", "
                    + string(field) + ")";
        }
        String cast = META + "Values.cast(" + expression + ", " + model.classLiteral(type) + ", " + string(field) + ")";
        return model.isGeneric(type) ? "(" + model.render(type) + ") " + cast : cast;
    }

    private static String defaultValue(TypeMirror type) {
        if (!type.getKind().isPrimitive()) {
            return "null";
        }
        return switch (type.getKind()) {
            case BOOLEAN -> "false";
            case CHAR -> "'\\0'";
            case BYTE -> "(byte) 0";
            case SHORT -> "(short) 0";
            default -> "0";
        };
    }

    // ------------------------------------------------------------------ constants

    // Each table lives in a holder class of its own: loading the metadata of all types at startup
    // costs one small object per type, and the tables follow when a type is first queried.

    private void fieldTable() {
        List<String> entries = new ArrayList<>();
        for (Model.Field f : m.fields.values()) {
            entries.add(f.disabledReason() == null
                    ? "field(" + string(f.name()) + ", " + string(f.path()) + ", " + f.throughCollection() + ")"
                    : "disabled(" + string(f.name()) + ", " + string(f.path()) + ", " + f.throughCollection() + ", "
                    + string(f.disabledReason()) + ")");
        }
        m.aliases.forEach((alias, name) -> entries.add("alias(" + string(alias) + ", " + string(name) + ")"));

        line("");
        line("    private static final class Fields {");
        line("        static final java.util.Map<java.lang.String, ir.sinqro.enigma.model.FieldMeta> TABLE = table();");
        StringBuilder calls = new StringBuilder();
        for (int from = 0, part = 0; from < entries.size(); from += CHUNK, part++) {
            calls.append("            part").append(part).append("(table);\n");
            line("");
            line("        private static void part" + part + "(" + META + "FieldTable table) {");
            for (String entry : entries.subList(from, Math.min(from + CHUNK, entries.size()))) {
                line("            table." + entry + ";");
            }
            line("        }");
        }
        line("");
        line("        private static java.util.Map<java.lang.String, ir.sinqro.enigma.model.FieldMeta> table() {");
        line("            " + META + "FieldTable table = new " + META + "FieldTable();");
        out.append(calls);
        line("            return table.build();");
        line("        }");
        line("    }");
    }

    private void columns() {
        line("");
        line("    private static final class Columns {");
        line("        static final java.util.List<" + Names.TYPE_METADATA + ".Column> LIST = java.util.List.of(");
        List<String> columns = m.columns.stream().map(c -> "                new " + Names.TYPE_METADATA + ".Column("
                + string(c.path()) + ", " + c.association() + ")").toList();
        line(columns.isEmpty() ? "        );"
                : "                new " + Names.TYPE_METADATA + ".Column[] {\n" + String.join(",\n", columns) + "});");
        if (!m.hierarchyFields.isEmpty()) {
            line("        static final java.util.List<java.lang.String> HIERARCHY = java.util.List.of("
                    + String.join(", ", m.hierarchyFields.stream().map(MetadataWriter::string).toList()) + ");");
        }
        line("    }");
    }

    private void plan() {
        line("");
        line("    private static final class Collections {");
        line("        static final " + PLAN + " PLAN = plan();");
        line("");
        line("        private static " + PLAN + " plan() {");
        Map<String, String> variables = new HashMap<>();
        String self = m.type.getQualifiedName().toString();
        for (Map.Entry<String, Model.Element> e : m.elements.entrySet()) {
            if (e.getValue().nested() == m.collections) {
                continue; // the DTO itself: it shares the top-level collections, written below
            }
            String variable = "element" + variables.size();
            line("            " + PLAN + ".DtoElement " + variable + " = new " + PLAN + ".DtoElement("
                    + e.getKey() + ".class,\n                    " + scalars(e.getValue()) + ",\n                    "
                    + collections(e.getValue().nested(), variables) + ");");
            variables.put(e.getKey(), variable);
        }
        line("            java.util.List<" + PLAN + ".CollectionPlan> collections = "
                + collections(m.collections, variables) + ";");
        line("            java.util.Map<java.lang.Class<?>, " + PLAN + ".DtoElement> definitions = new java.util.LinkedHashMap<>();");
        for (Map.Entry<String, Model.Element> e : m.recursive.entrySet()) {
            String definition = e.getValue().nested() == m.collections
                    ? "new " + PLAN + ".DtoElement(" + self + ".class, " + scalars(e.getValue()) + ", collections)"
                    : variables.get(e.getKey());
            line("            definitions.put(" + e.getKey() + ".class, " + definition + ");");
        }
        line("            return new " + PLAN + "(collections, definitions);");
        line("        }");
        line("    }");
    }

    private String scalars(Model.Element element) {
        return list(element.scalars().stream().map(s -> "new " + PLAN + ".ScalarField(" + string(s.property().name())
                + ", " + string(s.path()) + ", " + model.classLiteral(s.property().type()) + ")").toList());
    }

    private String collections(List<Model.Collection> collections, Map<String, String> variables) {
        return list(collections.stream().map(c -> {
            String element = c.dto() == null
                    ? "new " + PLAN + ".ScalarElement(" + model.classLiteral(c.elementType()) + ")"
                    : c.recursive() ? "new " + PLAN + ".RecursiveElement(" + c.dto() + ".class)"
                    : variables.get(c.dto());
            return "new " + PLAN + ".CollectionPlan(" + string(c.property().name()) + ", " + string(c.path()) + ", "
                    + PLAN + ".ContainerKind." + (c.set() ? "SET" : "LIST") + ", " + string(c.orderBy()) + ", "
                    + string(c.activeField()) + ", " + element + ")";
        }).toList());
    }

    private static String list(List<String> items) {
        return "java.util.List.of(" + String.join(",\n                            ", items) + ")";
    }

    // ------------------------------------------------------------------ text

    private void method(String signature, String body) {
        line("");
        line("    @java.lang.Override");
        line("    public " + signature + " {");
        line("        " + body);
        line("    }");
    }

    private void line(String text) {
        out.append(text).append('\n');
    }

    static String string(String value) {
        StringBuilder sb = new StringBuilder("\"");
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            switch (c) {
                case '"' -> sb.append("\\\"");
                case '\\' -> sb.append("\\\\");
                case '\n' -> sb.append("\\n");
                case '\r' -> sb.append("\\r");
                case '\t' -> sb.append("\\t");
                default -> {
                    if (c < 0x20 || c > 0x7e) {
                        sb.append(String.format("\\u%04x", (int) c));
                    } else {
                        sb.append(c);
                    }
                }
            }
        }
        return sb.append('"').toString();
    }
}
