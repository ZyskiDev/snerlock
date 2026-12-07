package social.imnotvery.snerlock.client.coreprotect;

import com.google.gson.*;
import com.mojang.serialization.DynamicOps;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.ComponentSerialization;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.*;

public final class CoreProtectLogStore {
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create();
    private static final int MAX_BYTES = 64 * 1024 * 1024;

    private CoreProtectLogStore() { }

    public static CoreProtectHistory.Session snapshot(CoreProtectHistory.Session session) {
        var copy = new CoreProtectHistory.Session(session.id, session.command, session.time, session.createdAt);
        copy.pages.putAll(session.pages);
        copy.totalPages = session.totalPages;
        copy.notice = session.notice;
        return copy;
    }

    public static Path write(Path directory, CoreProtectHistory.Session session, DynamicOps<JsonElement> ops) throws IOException {
        JsonObject root = new JsonObject();
        root.addProperty("format", "snerlock-coreprotect");
        root.addProperty("version", 1);
        JsonArray saved = new JsonArray();
        JsonObject item = new JsonObject();
        item.addProperty("id", session.id.toString());
        item.addProperty("command", session.command);
        item.addProperty("time", session.time);
        item.addProperty("createdAt", session.createdAt);
        item.addProperty("totalPages", session.totalPages);
        if (session.notice != null) item.add("notice", encode(session.notice, ops));
        JsonArray pages = new JsonArray();
        for (var page : session.pages.entrySet()) {
            JsonObject pageJson = new JsonObject();
            pageJson.addProperty("number", page.getKey());
            JsonArray entries = new JsonArray();
            for (var entry : page.getValue()) {
                JsonArray lines = new JsonArray();
                for (Component line : entry.lines()) lines.add(encode(line, ops));
                entries.add(lines);
            }
            pageJson.add("entries", entries);
            pages.add(pageJson);
        }
        item.add("pages", pages);
        saved.add(item);
        root.add("sessions", saved);
        byte[] bytes = GSON.toJson(root).getBytes(StandardCharsets.UTF_8);
        if (bytes.length > MAX_BYTES) throw new IOException("Session exceeds the 64 MB export limit");
        Files.createDirectories(directory);
        String timestamp = LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyy-MM-dd_HH-mm-ss"));
        Path target = directory.resolve("coreprotect_" + timestamp + "_" + UUID.randomUUID().toString().substring(0, 8) + ".json");
        Path temporary = Files.createTempFile(directory, ".coreprotect-", ".tmp");
        try {
            Files.write(temporary, bytes);
            try {
                Files.move(temporary, target, StandardCopyOption.ATOMIC_MOVE);
            } catch (AtomicMoveNotSupportedException ignored) {
                Files.move(temporary, target);
            }
        } finally {
            Files.deleteIfExists(temporary);
        }
        return target;
    }

    public static List<CoreProtectHistory.Session> read(Path path, DynamicOps<JsonElement> ops) throws IOException {
        byte[] bytes;
        try (var input = Files.newInputStream(path)) {
            bytes = input.readNBytes(MAX_BYTES + 1);
        }
        if (bytes.length > MAX_BYTES) throw new IOException("Log exceeds 64 MB");
        try {
            JsonObject root = JsonParser.parseString(new String(bytes, StandardCharsets.UTF_8)).getAsJsonObject();
            if (!"snerlock-coreprotect".equals(root.get("format").getAsString()) || root.get("version").getAsInt() != 1) {
                throw new IOException("Unsupported log format or version");
            }
            List<CoreProtectHistory.Session> sessions = new ArrayList<>();
            Set<UUID> ids = new HashSet<>();
            for (JsonElement element : root.getAsJsonArray("sessions")) {
                JsonObject item = element.getAsJsonObject();
                UUID id = UUID.fromString(item.get("id").getAsString());
                if (!ids.add(id)) throw new IOException("Duplicate session in log");
                var session = new CoreProtectHistory.Session(id, item.get("command").getAsString(), item.get("time").getAsString(), item.get("createdAt").getAsString());
                session.totalPages = item.get("totalPages").getAsInt();
                if (session.totalPages < 0) throw new IOException("Invalid page count");
                if (item.has("notice")) session.notice = decode(item.get("notice"), ops);
                for (JsonElement pageElement : item.getAsJsonArray("pages")) {
                    JsonObject page = pageElement.getAsJsonObject();
                    int number = page.get("number").getAsInt();
                    if (number < 1 || number > session.totalPages || session.pages.containsKey(number)) throw new IOException("Invalid page number");
                    List<CoreProtectHistory.Entry> entries = new ArrayList<>();
                    int lineCount = 0;
                    for (JsonElement entryElement : page.getAsJsonArray("entries")) {
                        List<Component> lines = new ArrayList<>();
                        for (JsonElement line : entryElement.getAsJsonArray()) {
                            if (++lineCount > 100) throw new IOException("Page exceeds 100 lines");
                            lines.add(decode(line, ops));
                        }
                        if (lines.isEmpty()) throw new IOException("Empty result entry");
                        entries.add(new CoreProtectHistory.Entry(List.copyOf(lines)));
                    }
                    session.pages.put(number, List.copyOf(entries));
                }
                sessions.add(session);
            }
            return List.copyOf(sessions);
        } catch (RuntimeException error) {
            throw new IOException("Invalid CoreProtect log: " + error.getMessage(), error);
        }
    }

    private static JsonElement encode(Component component, DynamicOps<JsonElement> ops) throws IOException {
        try {
            return ComponentSerialization.CODEC.encodeStart(ops, component).getOrThrow();
        } catch (RuntimeException error) {
            throw new IOException("Could not save chat component: " + error.getMessage(), error);
        }
    }

    private static Component decode(JsonElement json, DynamicOps<JsonElement> ops) throws IOException {
        try {
            return ComponentSerialization.CODEC.parse(ops, json).getOrThrow();
        } catch (RuntimeException error) {
            throw new IOException("Could not load chat component: " + error.getMessage(), error);
        }
    }

    public static List<Path> list(Path directory) throws IOException {
        if (!Files.isDirectory(directory)) return List.of();
        try (var files = Files.list(directory)) {
            return files.filter(Files::isRegularFile)
                    .filter(path -> path.getFileName().toString().toLowerCase(Locale.ROOT).endsWith(".json"))
                    .sorted(Comparator.comparing((Path path) -> path.getFileName().toString()).reversed()).toList();
        }
    }
}
