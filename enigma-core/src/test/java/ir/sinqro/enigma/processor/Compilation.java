package ir.sinqro.enigma.processor;

import ir.sinqro.enigma.metadata.MetadataRegistry;
import ir.sinqro.enigma.metadata.TypeMetadata;
import jakarta.persistence.Tuple;

import javax.tools.Diagnostic;
import javax.tools.DiagnosticCollector;
import javax.tools.JavaCompiler;
import javax.tools.JavaFileObject;
import javax.tools.SimpleJavaFileObject;
import javax.tools.StandardJavaFileManager;
import javax.tools.StandardLocation;
import javax.tools.ToolProvider;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.lang.reflect.Proxy;
import java.net.MalformedURLException;
import java.net.URI;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.stream.Stream;

/** Compiles sources with the processor and gives access to the outcome. */
final class Compilation {

    private static final String IMPORTS = """
            package test;
            import ir.sinqro.enigma.annotation.*;
            import ir.sinqro.enigma.grouping.HierarchyNode;
            import jakarta.persistence.*;
            import java.util.*;
            """;

    final boolean success;
    final List<String> errors;
    final List<String> warnings;
    final Path output;

    private Compilation(boolean success, List<Diagnostic<? extends JavaFileObject>> diagnostics, Path output) {
        this.success = success;
        this.errors = messages(diagnostics, Diagnostic.Kind.ERROR);
        this.warnings = messages(diagnostics, Diagnostic.Kind.WARNING);
        this.output = output;
    }

    /** @param body top-level classes of package {@code test}; none may be public */
    static Compilation of(Path directory, String body, String... options) {
        JavaCompiler compiler = ToolProvider.getSystemJavaCompiler();
        DiagnosticCollector<JavaFileObject> diagnostics = new DiagnosticCollector<>();
        JavaFileObject source = new SimpleJavaFileObject(URI.create("string:///test/Source.java"),
                JavaFileObject.Kind.SOURCE) {
            @Override
            public CharSequence getCharContent(boolean ignoreEncodingErrors) {
                return IMPORTS + body;
            }
        };
        List<String> arguments = new ArrayList<>(List.of("-Xlint:-options"));
        arguments.addAll(Arrays.asList(options));
        try (StandardJavaFileManager files = compiler.getStandardFileManager(diagnostics, Locale.ROOT, null)) {
            Files.createDirectories(directory);
            files.setLocationFromPaths(StandardLocation.CLASS_OUTPUT, List.of(directory));
            List<Path> classpath = new ArrayList<>();
            classpath.add(directory);
            for (String entry : System.getProperty("java.class.path").split(java.io.File.pathSeparator)) {
                classpath.add(Path.of(entry));
            }
            files.setLocationFromPaths(StandardLocation.CLASS_PATH, classpath);
            JavaCompiler.CompilationTask task =
                    compiler.getTask(null, files, diagnostics, arguments, null, List.of(source));
            task.setProcessors(List.of(new EnigmaProcessor()));
            return new Compilation(task.call(), diagnostics.getDiagnostics(), directory);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static List<String> messages(List<Diagnostic<? extends JavaFileObject>> all, Diagnostic.Kind kind) {
        return all.stream().filter(d -> d.getKind() == kind).map(d -> d.getMessage(Locale.ROOT)).toList();
    }

    TypeMetadata<?> metadata(String simpleName) {
        if (!success) {
            throw new AssertionError("Compilation failed: " + errors);
        }
        try {
            URLClassLoader loader = new URLClassLoader(new URL[]{output.toUri().toURL()}, getClass().getClassLoader());
            return MetadataRegistry.load(loader).require(loader.loadClass("test." + simpleName));
        } catch (MalformedURLException | ClassNotFoundException e) {
            throw new AssertionError(e);
        }
    }

    List<String> services() {
        Path file = output.resolve("META-INF/services/" + TypeMetadata.class.getName());
        try (Stream<String> lines = Files.lines(file)) {
            return lines.toList();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    static Tuple row(Object... values) {
        return (Tuple) Proxy.newProxyInstance(Compilation.class.getClassLoader(), new Class<?>[]{Tuple.class},
                (proxy, method, args) -> {
                    if (method.getName().equals("get") && args.length == 1 && args[0] instanceof Integer i) {
                        return values[i];
                    }
                    throw new UnsupportedOperationException(method.toString());
                });
    }
}
