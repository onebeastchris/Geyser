/*
 * Copyright (c) 2026 GeyserMC. http://geysermc.org
 *
 * Permission is hereby granted, free of charge, to any person obtaining a copy
 * of this software and associated documentation files (the "Software"), to deal
 * in the Software without restriction, including without limitation the rights
 * to use, copy, modify, merge, publish, distribute, sublicense, and/or sell
 * copies of the Software, and to permit persons to whom the Software is
 * furnished to do so, subject to the following conditions:
 *
 * The above copyright notice and this permission notice shall be included in
 * all copies or substantial portions of the Software.
 *
 * THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
 * IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY,
 * FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE
 * AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER
 * LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM,
 * OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN
 * THE SOFTWARE.
 *
 * @author GeyserMC
 * @link https://github.com/GeyserMC/Geyser
 */

package org.geysermc.geyser.pack;

import org.geysermc.geyser.registry.loader.ResourcePackLoader;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import java.util.zip.ZipOutputStream;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;

public class BrpakCacheTest {

    @TempDir
    private Path dir;

    @Test
    public void testConvert() throws IOException {
        Path brpak = convert("textures/", "manifest.json", "textures/Stone.png", "empty.txt", "a..b.txt");

        try (ZipFile zip = new ZipFile(brpak.toFile())) {
            assertEquals("BRPAK/1", zip.getComment());
            assertEquals(List.of("manifest.json", "textures/Stone.png", "empty.txt", "a..b.txt"), names(zip));
            for (ZipEntry entry : zip.stream().toList()) {
                assertEquals(ZipEntry.STORED, entry.getMethod(), entry.getName());
                assertArrayEquals(content(entry.getName()), zip.getInputStream(entry).readAllBytes(), entry.getName());
            }
        }
        // A .brpak is served as it is
        assertSame(brpak, BrpakCache.convert(brpak, dir.resolve("again.brpak")));
    }

    @Test
    public void testPackInFolder() throws IOException {
        Path brpak = convert("readme.txt", "MyPack\\textures\\stone.png", "MyPack\\manifest.json");
        try (ZipFile zip = new ZipFile(brpak.toFile())) {
            assertEquals(List.of("textures/stone.png", "manifest.json"), names(zip));
        }
        assertEquals("a4f8d1c2-0b6e-4c55-9d3a-7e2f1b8c9d01", ResourcePackLoader.readPack(brpak).build().uuid().toString());
    }

    @Test
    public void testRefusedNames() {
        assertThrows(IOException.class, () -> convert("manifest.json", "a.png", "A.png"));
        assertThrows(IOException.class, () -> convert("manifest.json", "textures/../a.png"));
        assertThrows(IOException.class, () -> convert("manifest.json", "/a.png"));
    }

    private Path convert(String... names) throws IOException {
        Path pack = dir.resolve("pack.zip");
        try (ZipOutputStream zip = new ZipOutputStream(Files.newOutputStream(pack))) {
            for (String name : names) {
                zip.putNextEntry(new ZipEntry(name));
                zip.write(content(name));
                zip.closeEntry();
            }
        }
        return BrpakCache.convert(pack, dir.resolve("pack.brpak"));
    }

    private static byte[] content(String name) {
        if (name.endsWith("manifest.json")) {
            return """
                {"format_version": 2, "header": {"name": "test", "description": "", "uuid": "a4f8d1c2-0b6e-4c55-9d3a-7e2f1b8c9d01", "version": [1, 0, 0], "min_engine_version": [1, 21, 0]},
                 "modules": [{"type": "resources", "uuid": "5b0e3f7a-2c1d-4e8f-a6b9-3d4c5e6f7a80", "version": [1, 0, 0]}]}
                """.getBytes(StandardCharsets.UTF_8);
        }
        return name.endsWith("/") || name.startsWith("empty") ? new byte[0] : name.repeat(20).getBytes(StandardCharsets.UTF_8);
    }

    private static List<String> names(ZipFile zip) {
        return zip.stream().map(ZipEntry::getName).toList();
    }
}
