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

import org.checkerframework.checker.nullness.qual.Nullable;
import org.geysermc.geyser.GeyserImpl;

import java.io.BufferedOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Stream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import java.util.zip.ZipOutputStream;

/**
 * Converts resource packs to .brpak files, which Bedrock 26.70 and above reads in place instead of extracting them.
 * <p>
 * A .brpak is a zip with the archive comment {@link #COMMENT} and only uncompressed entries. The client refuses the
 * whole pack if an entry breaks its rules, so a pack that can't follow them is not converted.
 */
public final class BrpakCache {

    static final String COMMENT = "BRPAK/1";
    private static final int MAX_ENTRIES = 500_000;
    private static final long MAX_ENTRY_SIZE = 256L * 1024 * 1024;

    private final Path directory;
    private final Map<Source, CompletableFuture<@Nullable Path>> converted = new ConcurrentHashMap<>();
    private final AtomicInteger nextFile = new AtomicInteger();

    /**
     * @param directory where to store the converted packs. Those of an earlier run are deleted.
     */
    public BrpakCache(Path directory) throws IOException {
        this.directory = Files.createDirectories(directory);
        try (Stream<Path> files = Files.list(directory)) {
            for (Path file : files.filter(file -> file.toString().endsWith(".brpak")).toList()) {
                Files.delete(file);
            }
        }
    }

    /**
     * Gets the .brpak for a pack, and starts converting the pack in the background if that hasn't happened yet.
     *
     * @return the .brpak, or null if it isn't ready or the pack can't be converted
     */
    public @Nullable Path get(Path pack) {
        try {
            Source source = new Source(pack, Files.getLastModifiedTime(pack));
            return converted.computeIfAbsent(source, $ -> CompletableFuture.supplyAsync(() -> tryConvert(pack))).getNow(null);
        } catch (IOException e) {
            GeyserImpl.getInstance().getLogger().debug("Could not read resource pack %s: %s", pack, e);
            return null;
        }
    }

    private @Nullable Path tryConvert(Path pack) {
        Path target = directory.resolve(nextFile.getAndIncrement() + ".brpak");
        try {
            return convert(pack, target);
        } catch (Exception e) {
            GeyserImpl.getInstance().getLogger().debug("Serving resource pack %s as a zip, it can't be converted to a .brpak: %s", pack, e);
            try {
                Files.deleteIfExists(target);
            } catch (IOException ignored) {
                // Deleted on the next start
            }
            return null;
        }
    }

    /**
     * @return the .brpak: the target, or the pack itself if it already is one
     * @throws IOException if the pack can't be read, or can't be stored in a way the client accepts
     */
    static Path convert(Path pack, Path target) throws IOException {
        try (ZipFile zip = new ZipFile(pack.toFile())) {
            if (COMMENT.equals(zip.getComment())) {
                return pack;
            }

            List<? extends ZipEntry> entries = zip.stream().filter(entry -> !name(entry).endsWith("/")).toList();
            if (entries.size() > MAX_ENTRIES) {
                throw new IOException("too many files: " + entries.size());
            }

            String root = root(entries);
            Set<String> names = new HashSet<>();
            try (ZipOutputStream out = new ZipOutputStream(new BufferedOutputStream(Files.newOutputStream(target)))) {
                out.setMethod(ZipOutputStream.STORED);
                out.setComment(COMMENT);
                for (ZipEntry entry : entries) {
                    if (!name(entry).startsWith(root)) {
                        continue;
                    }
                    String name = name(entry).substring(root.length());
                    // The client's lookup ignores case
                    if (name.startsWith("/") || ("/" + name + "/").contains("/../") || !names.add(name.toLowerCase(Locale.ROOT))) {
                        throw new IOException("invalid or duplicate file name: " + name);
                    }
                    if (entry.getSize() > MAX_ENTRY_SIZE) {
                        throw new IOException("file is too large: " + name);
                    }

                    ZipEntry stored = new ZipEntry(name);
                    stored.setTime(entry.getTime());
                    stored.setSize(entry.getSize());
                    stored.setCrc(entry.getCrc());
                    out.putNextEntry(stored);
                    try (InputStream in = zip.getInputStream(entry)) {
                        in.transferTo(out);
                    }
                    out.closeEntry();
                }
            }
            return target;
        }
    }

    /**
     * The folder the manifest is in: the root of the zip, or else its only top-level folder.
     */
    private static String root(List<? extends ZipEntry> entries) {
        String folder = "";
        for (ZipEntry entry : entries) {
            String name = name(entry);
            if (name.equals("manifest.json") || name.equals("pack_manifest.json")) {
                return "";
            }
            if (folder.isEmpty()) {
                folder = name.substring(0, name.indexOf('/') + 1);
            }
        }
        return folder;
    }

    /**
     * Some zip tools write \ as the folder separator, which a .brpak must not contain.
     */
    private static String name(ZipEntry entry) {
        return entry.getName().replace('\\', '/');
    }

    private record Source(Path pack, FileTime lastModified) {
    }
}
