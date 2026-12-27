package moe.plushie.armourers_workshop.core.client.render.element;

import java.io.IOException;
import java.nio.file.DirectoryIteratorException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.HashSet;

/** AMD DRM client memory in bytes. Shared buffers can appear in multiple clients. */
record DrmMemory(long vram, long gtt, long evicted) {
    private static final DrmMemory UNAVAILABLE = new DrmMemory(-1, -1, -1);
    private static final Path SELF = Path.of("/proc/self");

    static DrmMemory sample() {
        var clients = new HashSet<String>();
        long vram = 0, gtt = 0, evicted = 0;
        try (var descriptors = Files.newDirectoryStream(SELF.resolve("fd"))) {
            for (var fd : descriptors) {
                try {
                    var device = Files.readSymbolicLink(fd).toString();
                    if (!device.startsWith("/dev/dri/renderD") && !device.startsWith("/dev/dri/card")) continue;
                    var fields = new HashMap<String, String>();
                    for (var line : Files.readAllLines(SELF.resolve("fdinfo").resolve(fd.getFileName()))) {
                        int colon = line.indexOf(':');
                        if (colon > 0) fields.put(line.substring(0, colon), line.substring(colon + 1).strip());
                    }
                    if (!"amdgpu".equals(fields.get("drm-driver"))) continue;
                    var id = fields.get("drm-client-id");
                    if (id == null) return UNAVAILABLE;
                    if (!clients.add(fields.get("drm-pdev") + "/" + id)) continue;

                    // Legacy amdgpu memory keys are aliases of the resident counters.
                    vram = add(vram, fields.getOrDefault("drm-resident-vram", fields.get("drm-memory-vram")));
                    gtt = add(gtt, fields.getOrDefault("drm-resident-gtt", fields.get("drm-memory-gtt")));
                    evicted = add(evicted, fields.get("amd-evicted-vram"));
                } catch (IOException ignored) {
                    // A descriptor can close between listing it and reading its counters.
                }
            }
        } catch (IOException | DirectoryIteratorException | SecurityException ignored) {
            return UNAVAILABLE;
        }
        return clients.isEmpty() ? UNAVAILABLE : new DrmMemory(vram, gtt, evicted);
    }

    private static long add(long total, String value) {
        if (total < 0 || value == null) return -1;
        var parts = value.split("\\s+", 2);
        try {
            long count = Long.parseLong(parts[0]);
            return switch (parts.length == 1 ? "B" : parts[1]) {
                case "B" -> total + count;
                case "KiB" -> total + count * 1024;
                case "MiB" -> total + count * 1024 * 1024;
                default -> -1;
            };
        } catch (NumberFormatException ignored) {
            return -1;
        }
    }
}
