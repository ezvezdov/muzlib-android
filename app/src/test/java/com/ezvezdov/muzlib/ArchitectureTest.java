package com.ezvezdov.muzlib;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.List;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * Checks the dependency rules of the ports-and-adapters structure by scanning
 * the sources' imports: the core port stays plain Java, and only the composition
 * root knows which adapter implements it.
 */
public class ArchitectureTest {

    private static final Path SOURCES = Paths.get("src/main/java/com/ezvezdov/muzlib");

    @Test
    public void corePortDependsOnNothingButJava() throws IOException {
        assertEquals(List.of(), importsMatching("core", "import (android|androidx|com\\.chaquo|com\\.google|com\\.ezvezdov\\.muzlib\\.(python|ui|work|storage|playback))\\b.*"));
    }

    @Test
    public void backgroundWorkAndStorageDoNotKnowPython() throws IOException {
        for (String adapter : List.of("work", "storage", "playback")) {
            assertEquals(List.of(), importsMatching(adapter, "import (com\\.chaquo|com\\.ezvezdov\\.muzlib\\.python)\\b.*"));
        }
    }

    @Test
    public void uiDoesNotKnowPython() throws IOException {
        assertEquals(List.of(), importsMatching("ui", "import (com\\.chaquo|com\\.ezvezdov\\.muzlib\\.python)\\b.*"));
    }

    /** Lines "File: import ..." of the package's sources that match the regex. */
    private static List<String> importsMatching(String pkg, String regex) throws IOException {
        try (Stream<Path> files = Files.walk(SOURCES.resolve(pkg))) {
            return files.filter(p -> p.toString().endsWith(".java"))
                    .flatMap(p -> {
                        try {
                            return Files.readAllLines(p).stream()
                                    .map(String::trim)
                                    .filter(line -> line.matches(regex))
                                    .map(line -> p.getFileName() + ": " + line);
                        } catch (IOException e) {
                            throw new RuntimeException(e);
                        }
                    })
                    .collect(Collectors.toList());
        }
    }
}
