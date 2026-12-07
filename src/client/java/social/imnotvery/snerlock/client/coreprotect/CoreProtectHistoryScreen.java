package social.imnotvery.snerlock.client.coreprotect;

import com.mojang.blaze3d.Blaze3D;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.Style;
import net.minecraft.util.FormattedCharSequence;
import net.minecraft.resources.RegistryOps;
import com.google.gson.JsonElement;
import com.mojang.serialization.DynamicOps;
import com.mojang.serialization.JsonOps;
import org.jspecify.annotations.NonNull;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;

public final class CoreProtectHistoryScreen extends Screen {

    private final CoreProtectHistory history;
    private CoreProtectHistory.Session selected;
    private String sessionQuery = "";
    private String resultQuery = "";
    private int sessionOffset;
    private int resultOffset;
    private int sidebar;
    private int version = -1;
    private final List<FormattedCharSequence> resultLines = new ArrayList<>();
    private List<CoreProtectHistory.Session> visibleSessions = List.of();
    private Button auto;
    private Button capture;
    private Button deleteSession;
    private Button clearAll;
    private Button exportSession;
    private Button loadLogs;
    private boolean exporting;
    private String fileStatus = "";
    private long fileStatusUntil;

    public CoreProtectHistoryScreen(CoreProtectHistory history) {
        super(Component.literal("CoreProtect lookup history"));
        this.history = history;
        if (!history.sessions().isEmpty()) selected = history.sessions().getFirst();
    }

    @Override
    protected void init() {
        sidebar = Math.clamp(width / 3, 115, 210);
        capture = addRenderableWidget(Button.builder(captureLabel(), button -> {
            try {
                history.setCaptureEnabled(!history.captureEnabled());
                fileStatus = "";
                fileStatusUntil = 0;
                button.setMessage(captureLabel());
                refresh();
            } catch (IOException error) {
                reportFileStatus("Could not save capture setting: " + error.getMessage());
            }
        }).bounds(width - 130, 5, 120, 20).build());
        EditBox sessionSearch = addRenderableWidget(new EditBox(font, 10, 29, sidebar - 20, 20, Component.literal("Search sessions")));
        sessionSearch.setMaxLength(256);
        sessionSearch.setHint(Component.literal("Search sessions / all fields"));
        sessionSearch.setValue(sessionQuery);
        sessionSearch.setResponder(value -> { sessionQuery = value; sessionOffset = 0; refresh(); });
        EditBox resultSearch = addRenderableWidget(new EditBox(font, sidebar + 10, 29, width - sidebar - 20, 20, Component.literal("Filter results and tooltips")));
        resultSearch.setMaxLength(256);
        resultSearch.setHint(Component.literal("Filter results + tooltips (all words)"));
        resultSearch.setValue(resultQuery);
        resultSearch.setResponder(value -> { resultQuery = value; resultOffset = 0; refresh(); });
        auto = addRenderableWidget(Button.builder(Component.literal("Paginate"), button -> {
            fileStatus = "";
            if (history.automatic()) history.stop("Stopped by you");
            else if (selected != null) history.start(selected);
        }).bounds(sidebar + 10, height - 29, Math.min(155, width - sidebar - 80), 20).build());
        addRenderableWidget(Button.builder(Component.literal("Done"), button -> onClose())
                .bounds(width - 60, height - 29, 50, 20).build());
        deleteSession = addRenderableWidget(Button.builder(Component.literal("Delete session"), button -> {
            history.delete(selected);
            refresh();
        }).bounds(10, height - 53, sidebar - 20, 20).build());
        clearAll = addRenderableWidget(Button.builder(Component.literal("Clear all sessions"), button -> {
            history.clear();
            refresh();
        }).bounds(10, height - 29, sidebar - 20, 20).build());
        int fileButtonWidth = (width - sidebar - 28) / 3;
        exportSession = addRenderableWidget(Button.builder(Component.literal("Export session"), button -> exportSession(selected))
                .bounds(sidebar + 10, height - 53, fileButtonWidth, 20).build());
        addRenderableWidget(Button.builder(Component.literal("Open folder"), button -> {
            try {
                Path directory = logDirectory();
                Files.createDirectories(directory);
                Blaze3D.openPath(directory);
            } catch (IOException error) {
                reportFileStatus("Could not open folder: " + error.getMessage());
            }
        }).bounds(sidebar + 14 + fileButtonWidth, height - 53, fileButtonWidth, 20).build());
        loadLogs = addRenderableWidget(Button.builder(Component.literal("Load logs"), button ->
                minecraft.setScreenAndShow(new CoreProtectLogScreen(this, logDirectory(), componentOps())))
                .bounds(sidebar + 18 + fileButtonWidth * 2, height - 53, fileButtonWidth, 20).build());
        refresh();
    }

    private int top() { return 83; }
    private Component captureLabel() {
        return Component.literal("History capture: " + (history.captureEnabled() ? "ON" : "OFF"));
    }
    private int bottom() { return Math.max(top(), height - 72); }
    private int lineHeight() { return font.lineHeight + 3; }
    private int visibleLineCount() { return Math.max(1, (bottom() - top()) / lineHeight()); }
    private int sessionBottom() { return Math.max(54, height - 60); }
    private int visibleSessionCount() { return Math.max(1, (sessionBottom() - 54) / 36); }

    private void refresh() {
        version = history.revision();
        visibleSessions = history.sessions().stream().filter(session -> session.matches(sessionQuery)).toList();
        if (selected != null && !history.sessions().contains(selected)) {
            selected = visibleSessions.isEmpty() ? null : visibleSessions.getFirst();
            resultOffset = 0;
        }
        if (deleteSession != null) deleteSession.active = selected != null;
        if (clearAll != null) clearAll.active = !history.sessions().isEmpty();
        sessionOffset = Math.clamp(sessionOffset, 0, Math.max(0, visibleSessions.size() - visibleSessionCount()));
        resultLines.clear();
        if (selected != null) {
            if (selected.notice != null) resultLines.addAll(font.split(selected.notice, Math.max(30, width - sidebar - 28)));
            selected.pages.forEach((page, entries) -> {
                List<CoreProtectHistory.Entry> matches = entries.stream().filter(entry -> entry.matches(resultQuery)).toList();
                if (matches.isEmpty()) return;
                resultLines.add(Component.literal("Page " + page + "/" + selected.totalPages + "  |  " + matches.size() + " results")
                        .withStyle(style -> style.withColor(0x68DAD0)).getVisualOrderText());
                for (var entry : matches) {
                    for (Component line : entry.lines()) resultLines.addAll(font.split(line, Math.max(30, width - sidebar - 28)));
                    resultLines.add(FormattedCharSequence.EMPTY);
                }
            });
        }
        resultOffset = Math.clamp(resultOffset, 0, Math.max(0, resultLines.size() - visibleLineCount()));
    }

    @Override
    public void extractRenderState(@NonNull GuiGraphicsExtractor graphics, int mouseX, int mouseY, float partialTick) {
        if (version != history.revision()) refresh();
        graphics.fill(0, 0, width, height, 0xF0121720);
        graphics.fill(0, 0, sidebar, height, 0xFF1B2330);
        graphics.text(font, font.plainSubstrByWidth(title.getString(), width - 150), 10, 10, 0xFFFFFFFF);
        graphics.enableScissor(8, 54, sidebar - 4, sessionBottom());
        for (int i = sessionOffset; i < Math.min(visibleSessions.size(), sessionOffset + visibleSessionCount()); i++) {
            var session = visibleSessions.get(i);
            int y = 56 + (i - sessionOffset) * 36;
            graphics.fill(6, y - 2, sidebar - 6, y + 30, session == selected ? 0xFF30495C : 0xFF232F3E);
            graphics.text(font, session.time + "  " + session.pages.size() + "/" + (session.totalPages == 0 ? "?" : session.totalPages) + " pages", 11, y + 2, 0xFFB5D8E6);
            graphics.text(font, font.plainSubstrByWidth(session.command, sidebar - 24), 11, y + 16, 0xFFFFFFFF);
        }
        graphics.disableScissor();
        graphics.text(font, selected == null ? (history.captureEnabled() ? "Run /co l or /co lookup to begin" : "Enable history capture to record lookups") : font.plainSubstrByWidth(selected.command, width - sidebar - 20), sidebar + 10, 56, 0xFFFFFFFF);
        graphics.text(font, selected == null ? "" : selected.pages.size() + "/" + selected.totalPages + " pages saved | Hover details; click coordinates to teleport", sidebar + 10, 69, 0xFF9AAABD);
        graphics.enableScissor(sidebar + 8, top(), width - 8, bottom());
        var text = graphics.textRenderer(GuiGraphicsExtractor.HoveredTextEffects.TOOLTIP_AND_CURSOR);
        for (int i = resultOffset; i < Math.min(resultLines.size(), resultOffset + visibleLineCount()); i++) {
            text.accept(sidebar + 10, top() + (i - resultOffset) * lineHeight(), resultLines.get(i));
        }
        if (resultLines.isEmpty()) graphics.text(font, "No saved results match. Only received pages can be searched.", sidebar + 10, top() + 4, 0xFF9AAABD);
        graphics.disableScissor();
        if (resultLines.size() > visibleLineCount()) {
            int track = bottom() - top();
            int thumb = Math.max(12, track * visibleLineCount() / resultLines.size());
            int y = top() + (track - thumb) * resultOffset / (resultLines.size() - visibleLineCount());
            graphics.fill(width - 6, top(), width - 3, bottom(), 0xFF263548);
            graphics.fill(width - 6, y, width - 3, y + thumb, 0xFF68DAD0);
        }
        String status = System.currentTimeMillis() < fileStatusUntil ? fileStatus : history.status();
        graphics.text(font, font.plainSubstrByWidth(status, width - sidebar - 20), sidebar + 10, height - 66, 0xFF68DAD0);
        auto.setMessage(Component.literal(history.automatic() ? "Stop pagination" : "Paginate"));
        auto.active = history.automatic() || (history.canFetch(selected));
        exportSession.active = !exporting && selected != null;
        loadLogs.active = !exporting;
        super.extractRenderState(graphics, mouseX, mouseY, partialTick);
    }

    @Override
    public boolean mouseClicked(@NonNull MouseButtonEvent event, boolean doubleClick) {
        if (super.mouseClicked(event, doubleClick)) return true;
        if (event.button() != 0) return false;
        if (event.x() >= 6 && event.x() < sidebar - 6 && event.y() >= 54 && event.y() < sessionBottom()) {
            int index = sessionOffset + ((int) event.y() - 54) / 36;
            if (index < visibleSessions.size()) {
                selected = visibleSessions.get(index);
                resultOffset = 0;
                refresh();
                return true;
            }
        }
        if (event.x() >= sidebar + 10 && event.x() < width - 8 && event.y() >= top() && event.y() < bottom()) {
            int index = resultOffset + ((int) event.y() - top()) / lineHeight();
            if (index >= resultLines.size()) return false;
            float[] x = {sidebar + 10};
            Style[] hit = {null};
            resultLines.get(index).accept((charIndex, style, codepoint) -> {
                float advance = font.width(FormattedCharSequence.codepoint(codepoint, style));
                if (event.x() >= x[0] && event.x() < x[0] + advance) { hit[0] = style; return false; }
                x[0] += advance;
                return true;
            });
            if (hit[0] != null && hit[0].getClickEvent() != null) {
                ClickEvent click = hit[0].getClickEvent();
                if (click instanceof ClickEvent.RunCommand(String command) && minecraft.getConnection() != null) {
                    minecraft.getConnection().sendCommand(command.replaceFirst("^/", ""));
                } else defaultHandleClickEvent(click, minecraft, this);
                return true;
            }
        }
        return false;
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double horizontal, double vertical) {
        if (mouseX < sidebar) sessionOffset = Math.clamp(sessionOffset - (int) Math.signum(vertical), 0, Math.max(0, visibleSessions.size() - visibleSessionCount()));
        else resultOffset = Math.clamp(resultOffset - (int) (Math.signum(vertical) * 3), 0, Math.max(0, resultLines.size() - visibleLineCount()));
        return true;
    }

    @Override
    public boolean isPauseScreen() { return false; }

    private Path logDirectory() {
        return minecraft.gameDirectory.toPath().resolve("snerlock").resolve("coreprotect-logs");
    }

    private DynamicOps<JsonElement> componentOps() {
        var connection = minecraft.getConnection();
        return connection == null ? JsonOps.INSTANCE : RegistryOps.create(JsonOps.INSTANCE, connection.registryAccess());
    }

    private void exportSession(CoreProtectHistory.Session session) {
        if (exporting || session == null) return;
        var snapshot = CoreProtectLogStore.snapshot(session);
        var ops = componentOps();
        Path directory = logDirectory();
        exporting = true;
        reportFileStatus("Exporting session...");
        CompletableFuture.runAsync(() -> {
            try {
                Path file = CoreProtectLogStore.write(directory, snapshot, ops);
                minecraft.execute(() -> {
                    exporting = false;
                    reportFileStatus("Exported session: " + file.getFileName());
                });
            } catch (Exception error) {
                minecraft.execute(() -> {
                    exporting = false;
                    reportFileStatus("Export failed: " + error.getMessage());
                });
            }
        });
    }

    void logsLoaded(List<CoreProtectHistory.Session> sessions) {
        int count = history.loadSessions(sessions);
        if (!sessions.isEmpty()) {
            var firstId = sessions.getFirst().id;
            selected = history.sessions().stream().filter(session -> session.id.equals(firstId)).findFirst().orElse(selected);
            sessionQuery = "";
            resultQuery = "";
            sessionOffset = resultOffset = 0;
        }
        reportFileStatus("Loaded " + count + " session(s)" + (count < sessions.size() ? "; existing sessions skipped" : ""));
    }

    private void reportFileStatus(String message) {
        fileStatus = message;
        fileStatusUntil = System.currentTimeMillis() + 15_000;
    }
}
