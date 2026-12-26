package ir.sinqro.enigma.processor;

import javax.annotation.processing.AbstractProcessor;
import javax.annotation.processing.FilerException;
import javax.annotation.processing.ProcessingEnvironment;
import javax.annotation.processing.RoundEnvironment;
import javax.annotation.processing.SupportedAnnotationTypes;
import javax.annotation.processing.SupportedOptions;
import javax.lang.model.SourceVersion;
import javax.lang.model.element.AnnotationMirror;
import javax.lang.model.element.AnnotationValue;
import javax.lang.model.element.Element;
import javax.lang.model.element.ElementKind;
import javax.lang.model.element.TypeElement;
import javax.lang.model.type.TypeMirror;
import javax.tools.Diagnostic;
import javax.tools.FileObject;
import javax.tools.StandardLocation;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.TreeSet;

/**
 * Generates the {@code TypeMetadata} of every class annotated with {@code @DtoMapper} or
 * {@code @Entity}, and registers it as a service.
 * <p>
 * Option {@code enigma.entities=false} skips entities; they only need metadata if they are passed to
 * {@code queryAs} themselves.
 */
@SupportedAnnotationTypes({Names.DTO_MAPPER, Names.ENTITY})
@SupportedOptions(EnigmaProcessor.ENTITIES)
public final class EnigmaProcessor extends AbstractProcessor {

    static final String ENTITIES = "enigma.entities";

    private static final String SERVICES = "META-INF/services/" + Names.TYPE_METADATA;

    private final Set<String> generated = new TreeSet<>();
    /** Classes that refer to types other processors have yet to generate. */
    private Set<String> postponed = new LinkedHashSet<>();

    private TypeModel model;
    private boolean entities;
    private boolean enabled;
    private boolean generatedAnnotation;

    @Override
    public synchronized void init(ProcessingEnvironment env) {
        super.init(env);
        model = new TypeModel(env);
        entities = !"false".equals(env.getOptions().get(ENTITIES));
        enabled = env.getElementUtils().getTypeElement(Names.TYPE_METADATA) != null;
        generatedAnnotation = env.getElementUtils().getTypeElement("javax.annotation.processing.Generated") != null;
    }

    @Override
    public SourceVersion getSupportedSourceVersion() {
        return SourceVersion.latestSupported();
    }

    @Override
    public boolean process(Set<? extends TypeElement> annotations, RoundEnvironment round) {
        if (!enabled) {
            return false;
        }
        Set<String> candidates = new LinkedHashSet<>(postponed);
        postponed = new LinkedHashSet<>();
        for (TypeElement annotation : annotations) {
            for (Element element : round.getElementsAnnotatedWith(annotation)) {
                if (element instanceof TypeElement type) {
                    candidates.add(type.getQualifiedName().toString());
                }
            }
        }
        for (String name : candidates) {
            TypeElement type = processingEnv.getElementUtils().getTypeElement(name);
            if (type != null) {
                process(type, round.processingOver());
            }
        }
        if (round.processingOver() && !round.errorRaised() && !generated.isEmpty()) {
            writeServices();
        }
        return false; // other processors handle @Entity too
    }

    private void process(TypeElement type, boolean last) {
        AnnotationMirror mapper = Property.find(type, Names.DTO_MAPPER);
        if (mapper == null && (!entities || !model.isAccessible(type, model.packageOf(type)))) {
            return;
        }
        try {
            TypeElement entity = mapper == null ? type : entityOf(type, mapper);
            Model analyzed = new Analyzer(model,
                    (element, message) -> report(Diagnostic.Kind.WARNING, message, element, type))
                    .analyze(type, entity, mapper != null);
            String source = new MetadataWriter(model, analyzed).write(generatedAnnotation);
            write(type, entity, source);
        } catch (UnresolvedTypeException e) {
            if (last) {
                report(Diagnostic.Kind.WARNING, "No Enigma metadata generated: " + e.getMessage(), type, type);
            } else {
                postponed.add(type.getQualifiedName().toString());
            }
        } catch (MappingException e) {
            report(Diagnostic.Kind.ERROR, e.getMessage(), e.element, type);
        }
    }

    private TypeElement entityOf(TypeElement dto, AnnotationMirror mapper) {
        if (dto.getKind() != ElementKind.CLASS && dto.getKind() != ElementKind.RECORD) {
            throw new MappingException(dto, "@DtoMapper is only supported on classes and records");
        }
        AnnotationValue value = Property.value(mapper, "value");
        TypeElement entity = value != null && value.getValue() instanceof TypeMirror type ? model.asElement(type) : null;
        if (entity == null) {
            throw new UnresolvedTypeException("The entity of @DtoMapper on " + dto + " cannot be resolved");
        }
        return entity;
    }

    private void write(TypeElement type, TypeElement entity, String source) {
        String name = MetadataWriter.qualifiedName(model, type);
        try (Writer writer = processingEnv.getFiler().createSourceFile(name, type, entity).openWriter()) {
            writer.write(source);
            generated.add(name);
        } catch (FilerException alreadyGenerated) {
            generated.add(name);
        } catch (IOException e) {
            report(Diagnostic.Kind.ERROR, "Cannot write " + name + ": " + e.getMessage(), type, type);
        }
    }

    /** Merges with the existing file: an incremental build only processes the changed classes. */
    private void writeServices() {
        Set<String> services = new TreeSet<>(generated);
        try {
            FileObject existing = processingEnv.getFiler().getResource(StandardLocation.CLASS_OUTPUT, "", SERVICES);
            try (BufferedReader reader = new BufferedReader(
                    new InputStreamReader(existing.openInputStream(), StandardCharsets.UTF_8))) {
                reader.lines().map(String::trim)
                        .filter(line -> !line.isEmpty() && processingEnv.getElementUtils().getTypeElement(line) != null)
                        .forEach(services::add);
            }
        } catch (IOException | RuntimeException none) {
            // First build of this module.
        }
        try (Writer writer = processingEnv.getFiler()
                .createResource(StandardLocation.CLASS_OUTPUT, "", SERVICES).openWriter()) {
            for (String service : services) {
                writer.write(service + "\n");
            }
        } catch (IOException e) {
            processingEnv.getMessager().printMessage(Diagnostic.Kind.ERROR, "Cannot write " + SERVICES + ": " + e);
        }
    }

    /** Messages on elements of other compilation units have no position, so the class is named too. */
    private void report(Diagnostic.Kind kind, String message, Element element, TypeElement type) {
        processingEnv.getMessager().printMessage(kind, "[enigma] " + type.getSimpleName() + ": " + message, element);
    }
}
