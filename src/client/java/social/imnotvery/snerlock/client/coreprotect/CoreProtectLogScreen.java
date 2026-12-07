package social.imnotvery.snerlock.client.coreprotect;

import com.google.gson.JsonElement;
import com.mojang.blaze3d.Blaze3D;
import com.mojang.serialization.DynamicOps;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.CompletableFuture;

public final class CoreProtectLogScreen extends Screen {

    private final CoreProtectHistoryScreen parent;
    private final Path directory;
    private final DynamicOps<JsonElement> ops;
    private List<Path> files = List.of();
    private int page;
    private boolean loading;
    private String status = "";

    public CoreProtectLogScreen(CoreProtectHistoryScreen parent, Path directory, DynamicOps<JsonElement> ops) {
        super(Component.literal("Load CoreProtect logs"));
        this.parent = parent;
        this.directory = directory;
        this.ops = ops;
    }

    private int pageSize() { return Math.max(1, (height - 116) / 24); }

    @Override
    protected void init() {
        try {
            files = CoreProtectLogStore.list(directory);
        } catch (IOException error) {
            status = "Could not list logs: " + error.getMessage();
        }
        page = Math.clamp(page, 0, Math.max(0, (files.size() - 1) / pageSize()));
        int left = Math.max(10, (width - 600) / 2);
        int buttonWidth = width - left * 2;
        for (int i = page * pageSize(); i < Math.min(files.size(), (page + 1) * pageSize()); i++) {
            Path file = files.get(i);
            addRenderableWidget(Button.builder(Component.literal(font.plainSubstrByWidth(file.getFileName().toString(), buttonWidth - 12)), button -> load(file))
                    .bounds(left, 52 + (i % pageSize()) * 24, buttonWidth, 20).build());
        }
        var previous = addRenderableWidget(Button.builder(Component.literal("Previous"), button -> { page--; rebuildWidgets(); })
                .bounds(left, height - 63, 65, 20).build());
        previous.active = page > 0;
        var next = addRenderableWidget(Button.builder(Component.literal("Next"), button -> { page++; rebuildWidgets(); })
                .bounds(width - left - 65, height - 63, 65, 20).build());
        next.active = (page + 1) * pageSize() < files.size();
        addRenderableWidget(Button.builder(Component.literal("Open folder"), button -> {
            try {
                Files.createDirectories(directory);
                Blaze3D.openPath(directory);
            } catch (IOException error) { status = "Could not open folder: " + error.getMessage(); }
        }).bounds(left, height - 28, 90, 20).build());
        addRenderableWidget(Button.builder(Component.literal("Refresh"), button -> rebuildWidgets())
                .bounds(left + 94, height - 28, 65, 20).build());
        addRenderableWidget(Button.builder(Component.literal("Back"), button -> onClose())
                .bounds(width - left - 55, height - 28, 55, 20).build());
    }

    private void load(Path file) {
        if (loading) return;
        loading = true;
        status = "Loading " + file.getFileName() + "...";
        clearWidgets();
        CompletableFuture.runAsync(() -> {
            try {
                var sessions = CoreProtectLogStore.read(file, ops);
                minecraft.execute(() -> {
                    parent.logsLoaded(sessions);
                    minecraft.setScreenAndShow(parent);
                });
            } catch (Exception error) {
                minecraft.execute(() -> {
                    loading = false;
                    status = "Load failed: " + error.getMessage();
                    rebuildWidgets();
                });
            }
        });
    }

    @Override
    public void onFilesDrop(List<Path> paths) {
        if (!paths.isEmpty()) load(paths.getFirst());
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float partialTick) {
        graphics.fill(0, 0, width, height, 0xF0121720);
        graphics.centeredText(font, title, width / 2, 12, 0xFFFFFFFF);
        graphics.centeredText(font, "Choose a log, or drop an exported JSON file here", width / 2, 30, 0xFF9AAABD);
        if (files.isEmpty() && !loading) graphics.centeredText(font, "No exported logs yet", width / 2, 58, 0xFF9AAABD);
        graphics.centeredText(font, (page + 1) + "/" + Math.max(1, (files.size() + pageSize() - 1) / pageSize()), width / 2, height - 57, 0xFF9AAABD);
        graphics.text(font, font.plainSubstrByWidth(status, width - 20), 10, height - 40, 0xFF68DAD0);
        super.extractRenderState(graphics, mouseX, mouseY, partialTick);
    }

    @Override
    public void onClose() { minecraft.setScreenAndShow(parent); }

    @Override
    public boolean isPauseScreen() { return false; }
}
