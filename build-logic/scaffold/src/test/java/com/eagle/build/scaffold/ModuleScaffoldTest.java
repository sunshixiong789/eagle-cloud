package com.eagle.build.scaffold;

import com.eagle.build.template.TemplateIdentity;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.io.TempDir;
import java.nio.file.Files;
import java.nio.file.Path;
import java.io.IOException;

import static org.junit.jupiter.api.Assertions.*;

class ModuleScaffoldTest {
    @Test
    @DisplayName("拒绝路径穿越、保留词、目录链接及已有模块，默认无跨域接口或权限")
    void shouldRefuseUnsafePathsWhenGeneratingModules(@TempDir Path tmp) throws IOException {
        var root = tmp.toRealPath();
        for (String bad : new String[]{"../abc", "class", "common", "a.b", "Test", "a/b"}) {
            assertThrows(IllegalArgumentException.class,
                    () -> ModuleScaffold.generate(root, bad, ModuleScaffold.Level.L1));
        }
        Path parent = root.resolve(TemplateIdentity.currentRepo().groupPath()).resolve("system");
        for (var level : ModuleScaffold.Level.values()) {
            String name = "sample" + level.ordinal();
            ModuleScaffold.generate(root, name, level);
            Path folder = parent.resolve(name);
            assertEquals(level == ModuleScaffold.Level.L3, Files.exists(folder.resolve("domain/port")));
            assertEquals(level != ModuleScaffold.Level.L1, Files.exists(folder.resolve("domain/repository")));
            try (var files = Files.walk(folder)) {
                for (var file : files.filter(Files::isRegularFile).toList()) {
                    String body = Files.readString(file);
                    assertFalse(body.contains("NamedInterface") || body.contains("Mapping") || body.contains("Authorize"));
                }
            }
            Path marker = folder.resolve("package-info.java");
            assertTrue(Files.readString(marker).contains("allowedDependencies = {}"));
            Files.writeString(marker, "keep");
            assertThrows(IOException.class, () -> ModuleScaffold.generate(root, name, level));
            assertEquals("keep", Files.readString(marker));
        }
        var link = Files.createSymbolicLink(root.resolve("alias"), parent);
        assertThrows(IOException.class, () -> ModuleScaffold.generate(link, "linked", ModuleScaffold.Level.L2));
    }
}
