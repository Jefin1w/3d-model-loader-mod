package dev.modelmod;

import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.CompletableFuture;

public class DropScreen extends Screen {
    private String status = "Drag an .obj or .glb file onto this window";
    private boolean loading;

    public DropScreen() {
        super(Component.literal("Model Dropper"));
    }

    @Override
    protected void init() {
        addRenderableWidget(Button.builder(Component.literal("Remove model"), b -> PlacedModel.remove())
                .bounds(width / 2 - 105, height / 2 + 50, 100, 20).build());
        addRenderableWidget(Button.builder(Component.literal("Close"), b -> onClose())
                .bounds(width / 2 + 5, height / 2 + 50, 100, 20).build());
    }

    @Override
    public void onFilesDrop(List<Path> paths) {
        if (loading) return;
        Path obj = paths.stream()
                .filter(p -> p.toString().toLowerCase().matches("(?s).*\\.(obj|glb)"))
                .findFirst().orElse(null);
        if (obj == null) {
            status = "Only .obj and .glb models are supported";
            return;
        }
        loading = true;
        status = "Loading " + obj.getFileName() + "...";
        CompletableFuture.supplyAsync(() -> {
            try {
                ObjModel loaded = ObjModel.load(obj);
                loaded.buildLods();
                return loaded;
            } catch (Exception e) {
                throw new RuntimeException(e.getMessage(), e);
            }
        }).whenCompleteAsync((model, error) -> {
            loading = false;
            if (error != null) {
                status = "Failed: " + error.getCause().getMessage();
                return;
            }
            PlacedModel.place(model);
            status = "Loaded " + model.triangleCount + " triangles";
            if (minecraft.gui.screen() == this) onClose();
        }, minecraft);
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor g, int mouseX, int mouseY, float delta) {
        super.extractRenderState(g, mouseX, mouseY, delta);
        g.outline(width / 2 - 140, height / 2 - 50, 280, 80, 0xFFFFFFFF);
        g.centeredText(font, title, width / 2, height / 2 - 70, 0xFFFFFFFF);
        g.centeredText(font, status, width / 2, height / 2 - 14, 0xFFFFFF55);
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }
}
