package io.github.carstenartur.document;

import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class CoreTest {
    @Test void portableDocumentCoreHasNoFormatOrDesktopDependencies() throws Exception {
        Path classes=Path.of(Page.class.getProtectionDomain().getCodeSource().getLocation().toURI());
        try (var jar = Files.isDirectory(classes) ? null : java.nio.file.FileSystems.newFileSystem(classes)) {
            checkClasses(jar == null ? classes : jar.getPath("/"));
        }
    }
    private static void checkClasses(Path classes) throws Exception {
        try(var files=Files.walk(classes.resolve("io/github/carstenartur/document"))){
            var binaries=files.filter(p->p.toString().endsWith(".class")).toList();
            assertFalse(binaries.isEmpty());
            for(var file:binaries){
                var data=Files.readString(file,java.nio.charset.StandardCharsets.ISO_8859_1);
                for(String forbidden:new String[]{"io/github/carstenartur/afp/","io/github/carstenartur/postscript/","java/awt/","javax/imageio/","org/teavm/"})
                    if (!file.getParent().endsWith("desktop") || forbidden.startsWith("io/"))
                        assertFalse(data.contains(forbidden),file+" -> "+forbidden);
            }
        }
    }

}
