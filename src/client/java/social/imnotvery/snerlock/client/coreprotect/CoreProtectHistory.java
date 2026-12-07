package social.imnotvery.snerlock.client.coreprotect;

import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.HoverEvent;
import net.minecraft.network.chat.Style;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import social.imnotvery.snerlock.Snerlock;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalTime;
import java.time.Instant;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.function.Consumer;
import java.util.regex.Pattern;

public final class CoreProtectHistory {
    private static final Pattern COMMAND = Pattern.compile("(?i)^(?:coreprotect:)?(?:co|coreprotect)\\s+(l|lookup|page)(?:\\s+(.*))?$");
    private static final Pattern PAGE_ARGUMENT = Pattern.compile("(?i)(?:\\d+(?::\\d+)?|(?:page|p):\\d+)");
    private static final Pattern PAGE = Pattern.compile("^(?:◀\\s*)?Page\\s+(\\d+)\\s*/\\s*(\\d+)", Pattern.CASE_INSENSITIVE);
    private static final Pattern CORE_PROTECT_COMMAND = Pattern.compile("(?i)^(?:coreprotect:)?(?:co|coreprotect)(?:\\s.*)?$");
    private static final Pattern FORMAT = Pattern.compile("(?i)\u00a7[0-9a-fk-orx]");
    private static final Pattern RESULT_LINE = Pattern.compile("^(?:\\d*\\.?\\d+/[a-z]+\\s+ago\\s+.*|\\^\\s*\\(x.*)$", Pattern.CASE_INSENSITIVE);
    private static final long SINGLE_PAGE_IDLE_MILLIS = 2_000;
    private final List<Session> sessions = new ArrayList<>();
    private final List<Component> incoming = new ArrayList<>();
    private Session active;
    private boolean searching;
    private boolean receiving;
    private boolean automatic;
    private boolean awaiting;
    private boolean currentLookupValid;
    private boolean inferredSinglePage;
    private long lastResultAt;
    private long deadline;
    private long nextPageAt;
    private int requestedPage;
    private int revision;
    private String status = "";
    private final Path settingsPath;
    private boolean captureEnabled;

    public CoreProtectHistory(Path settingsPath) {
        this.settingsPath = settingsPath;
        if (Files.exists(settingsPath)) {
            try {
                var settings = JsonParser.parseString(Files.readString(settingsPath)).getAsJsonObject();
                var enabled = settings.get("captureEnabled");
                captureEnabled = enabled != null && enabled.isJsonPrimitive()
                        && enabled.getAsJsonPrimitive().isBoolean() && enabled.getAsBoolean();
            } catch (IOException | RuntimeException error) {
                Snerlock.LOGGER.warn("Could not load history capture setting; capture remains off", error);
            }
        }
    }

    public boolean captureEnabled() { return captureEnabled; }

    public void setCaptureEnabled(boolean enabled) throws IOException {
        JsonObject settings = new JsonObject();
        settings.addProperty("captureEnabled", enabled);
        Files.createDirectories(settingsPath.getParent());
        Files.writeString(settingsPath, settings.toString());
        captureEnabled = enabled;
        stop(enabled ? "History capture on: run a new lookup" : "History capture off");
        incoming.clear();
        active = null;
        searching = receiving = awaiting = currentLookupValid = inferredSinglePage = false;
        revision++;
    }

    public void handleCommand(String command) {
        if (!captureEnabled) return;
        String normalized = command.replaceFirst("^/", "").trim();
        var match = COMMAND.matcher(normalized);
        if (CORE_PROTECT_COMMAND.matcher(normalized).matches()) finishShortResponse();
        if (!match.matches()) {
            if (CORE_PROTECT_COMMAND.matcher(normalized).matches() && !normalized.matches("(?i)^\\S+\\s+tp(?:\\s.*)?$")) {
                stop("Paused: CoreProtect context changed");
                currentLookupValid = false;
                awaiting = searching = receiving = false;
                incoming.clear();
                inferredSinglePage = false;
            }
            return;
        }
        String args = Objects.toString(match.group(2), "").trim();
        boolean navigation = match.group(1).equalsIgnoreCase("page") || PAGE_ARGUMENT.matcher(args).matches();
        if (navigation && !currentLookupValid) {
            stop("Run /co l or /co lookup to start a saved search");
            return;
        }
        stop("Paused by command");
        incoming.clear();
        inferredSinglePage = false;
        receiving = false;
        searching = false;
        if (!navigation) {
            active = new Session("/" + command.replaceFirst("^/", ""));
            sessions.addFirst(active);
            revision++;
            currentLookupValid = true;
        }
        status = "Waiting for lookup results";
        deadline = System.currentTimeMillis() + 30_000;
        awaiting = true;
    }

    public void handleMessage(Component message) {
        if (!captureEnabled) return;
        if (active == null) return;
        String plain = normalize(message.getString());
        long now = System.currentTimeMillis();
        if (awaiting && plain.equalsIgnoreCase("CoreProtect - Lookup searching. Please wait...")) {
            incoming.clear();
            searching = true;
            receiving = false;
            nextPageAt = 0;
            deadline = now + 30_000;
            return;
        }
        if (searching && plain.matches("-+\\s*CoreProtect\\s*\\|\\s*Lookup Results\\s*-+")) {
            receiving = true;
            searching = false;
            return;
        }
        if (awaiting && plain.startsWith("CoreProtect - ")) {
            active.notice = message.copy();
            searching = receiving = false;
            awaiting = false;
            incoming.clear();
            stop(plain);
            revision++;
            return;
        }
        var page = PAGE.matcher(plain);

        if (!receiving && inferredSinglePage && (page.find() || RESULT_LINE.matcher(plain).matches())) {
            receiving = true;
            awaiting = true;
            deadline = now + 30_000;
        }
        if (!receiving) return;
        page.reset();
        if (page.find()) {
            try {
                int number = Integer.parseInt(page.group(1));
                int total = Integer.parseInt(page.group(2));
                if (number < 1 || total < number) throw new NumberFormatException();
                active.pages.put(number, group(incoming));
                active.totalPages = total;
                inferredSinglePage = false;
                incoming.clear();
                receiving = false;
                awaiting = false;
                revision++;
                if (automatic) {
                    if (requestedPage != 0 && requestedPage != number) stop("Stopped: unexpected page");
                    else scheduleNext(now);
                } else status = "Saved page " + number + "/" + total;
            } catch (NumberFormatException ignored) {
                stop("Stopped: invalid page count");
                receiving = false;
                awaiting = false;
            }
            return;
        }
        incoming.add(message.copy());
        lastResultAt = now;
        if (incoming.size() > 100) {
            receiving = false;
            awaiting = false;
            incoming.clear();
            stop("Stopped: page exceeded 100 lines");
        }
    }

    private static List<Entry> group(List<Component> lines) {
        List<Entry> result = new ArrayList<>();
        for (Component line : lines) {
            String plain = normalize(line.getString());
            if (plain.isBlank()) continue;
            if (plain.startsWith("^ (") && !result.isEmpty()) {
                Entry previous = result.removeLast();
                List<Component> joined = new ArrayList<>(previous.lines());
                joined.add(line);
                result.add(new Entry(List.copyOf(joined)));
            } else result.add(new Entry(List.of(line)));
        }
        return List.copyOf(result);
    }

    public void tick(Minecraft client) {
        if (!captureEnabled) return;
        if (client.getConnection() == null) return;
        tick(System.currentTimeMillis(), command -> client.getConnection().sendCommand(command));
    }

    void tick(long now, Consumer<String> sendCommand) {
        if (receiving && now - lastResultAt >= SINGLE_PAGE_IDLE_MILLIS) finishShortResponse();
        if (awaiting && now > deadline) {
            searching = receiving = false;
            awaiting = false;
            incoming.clear();
            stop("Stopped: no complete page received within 30 seconds");
        }
        if (automatic && nextPageAt != 0 && now >= nextPageAt) {
            int next = firstMissingPage();
            nextPageAt = 0;
            sendCommand.accept("co page " + next);
            automatic = true;
            awaiting = true;
            requestedPage = next;
            deadline = now + 30_000;
            status = "Fetching page " + next + "/" + active.totalPages;
        }
    }

    private void finishShortResponse() {
        if (active == null || !receiving || incoming.isEmpty()
                || (active.totalPages != 0 && !inferredSinglePage)) return;
        active.pages.put(1, group(incoming));
        active.totalPages = 1;
        inferredSinglePage = true;
        receiving = awaiting = searching = false;
        stop("Saved single-page results");
        revision++;
    }

    public void start(Session session) {
        if (!canFetch(session)) return;
        automatic = true;
        requestedPage = 0;
        scheduleNext(System.currentTimeMillis());
    }

    private int firstMissingPage() {
        int page = 1;
        while (active.pages.containsKey(page) && page <= active.totalPages) page++;
        return page;
    }

    private void scheduleNext(long now) {
        requestedPage = 0;
        if (firstMissingPage() > active.totalPages) stop("All pages captured");
        else {
            nextPageAt = now + 1_000;
            status = "Auto-pagination running";
        }
    }

    public void stop(String reason) {
        automatic = false;
        nextPageAt = 0;
        requestedPage = 0;
        status = reason;
    }

    public void clear() {
        stop("");
        sessions.clear();
        incoming.clear();
        active = null;
        searching = receiving = false;
        awaiting = false;
        currentLookupValid = false;
        inferredSinglePage = false;
        revision++;
    }

    public void delete(Session session) {
        if (!sessions.remove(session)) return;
        if (session == active) {
            stop("Session deleted");
            incoming.clear();
            active = null;
            searching = receiving = awaiting = false;
            currentLookupValid = false;
            inferredSinglePage = false;
        }
        revision++;
    }

    public List<Session> sessions() { return Collections.unmodifiableList(sessions); }

    public int loadSessions(List<Session> loaded) {
        Set<UUID> existing = new HashSet<>();
        sessions.forEach(session -> existing.add(session.id));
        List<Session> added = loaded.stream().filter(session -> existing.add(session.id)).toList();
        sessions.addAll(0, added);
        if (!added.isEmpty()) revision++;
        return added.size();
    }
    public int revision() { return revision; }
    public boolean automatic() { return automatic; }
    public String status() { return status; }
    public boolean canFetch(Session session) {
        return captureEnabled && session != null && session == active && currentLookupValid && !awaiting && session.totalPages > session.pages.size();
    }

    static String normalize(String value) {
        return FORMAT.matcher(value).replaceAll("").replace('\u00a0', ' ').trim();
    }

    static String searchable(Component component) {
        StringBuilder text = new StringBuilder();
        component.visit((style, value) -> {
            text.append(' ').append(value);
            if (style.getHoverEvent() instanceof HoverEvent.ShowText(Component value1)) text.append(' ').append(value1.getString());
            else if (style.getHoverEvent() instanceof HoverEvent.ShowEntity(HoverEvent.EntityTooltipInfo entity)) {
                entity.getTooltipLines().forEach(line -> text.append(' ').append(line.getString()));
            } else if (style.getHoverEvent() != null) text.append(' ').append(style.getHoverEvent());
            if (style.getClickEvent() != null) text.append(' ').append(style.getClickEvent());
            if (style.getInsertion() != null) text.append(' ').append(style.getInsertion());
            return Optional.empty();
        }, Style.EMPTY);
        return normalize(text.toString()).toLowerCase(Locale.ROOT);
    }

    static boolean matches(String haystack, String query) {
        return Arrays.stream(query.toLowerCase(Locale.ROOT).trim().split("\\s+")).allMatch(haystack::contains);
    }

    public static final class Session {
        public final UUID id;
        public final String command;
        public final String time;
        public final String createdAt;
        public final SortedMap<Integer, List<Entry>> pages = new TreeMap<>();
        public int totalPages;
        public Component notice;
        private Session(String command) {
            this(UUID.randomUUID(), command, LocalTime.now().format(DateTimeFormatter.ofPattern("HH:mm:ss")), Instant.now().toString());
        }
        Session(UUID id, String command, String time, String createdAt) {
            this.id = id;
            this.command = command;
            this.time = time;
            this.createdAt = createdAt;
        }
        public boolean matches(String query) {
            String metadata = (command + " " + time).toLowerCase(Locale.ROOT);
            return CoreProtectHistory.matches(metadata, query)
                    || pages.values().stream().flatMap(List::stream).anyMatch(entry -> CoreProtectHistory.matches(metadata + " " + entry.searchText(), query))
                    || (notice != null && CoreProtectHistory.matches(metadata + " " + searchable(notice), query));
        }
    }

    public record Entry(List<Component> lines, String searchText) {
        Entry(List<Component> lines) { this(lines, lines.stream().map(CoreProtectHistory::searchable).reduce("", (a, b) -> a + " " + b)); }
        public boolean matches(String query) { return CoreProtectHistory.matches(searchText, query); }
    }
}
