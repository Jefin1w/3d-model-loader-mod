package dev.modelmod;

import com.mojang.blaze3d.platform.InputConstants;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keymapping.v1.KeyMappingHelper;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderEvents;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.world.phys.Vec3;
import org.lwjgl.sdl.SDLScancode;

public class ModelMod implements ClientModInitializer {
    private KeyMapping open, grab, freeze, forward, back, left, right, up, down,
            yaw, pitch, roll, bigger, smaller;

    private static final KeyMapping.Category CATEGORY =
            KeyMapping.Category.register(Identifier.fromNamespaceAndPath("modelmod", "main"));

    private static KeyMapping key(String name, int code) {
        return KeyMappingHelper.registerKeyMapping(new KeyMapping(
                "key.modelmod." + name, InputConstants.Type.KEYBOARD, code, CATEGORY));
    }

    @Override
    public void onInitializeClient() {
        open = key("open", SDLScancode.SDL_SCANCODE_M);
        grab = key("grab", SDLScancode.SDL_SCANCODE_G);
        freeze = key("freeze", SDLScancode.SDL_SCANCODE_B);
        forward = key("forward", SDLScancode.SDL_SCANCODE_UP);
        back = key("back", SDLScancode.SDL_SCANCODE_DOWN);
        left = key("left", SDLScancode.SDL_SCANCODE_LEFT);
        right = key("right", SDLScancode.SDL_SCANCODE_RIGHT);
        up = key("up", SDLScancode.SDL_SCANCODE_PAGEUP);
        down = key("down", SDLScancode.SDL_SCANCODE_PAGEDOWN);
        yaw = key("yaw", SDLScancode.SDL_SCANCODE_R);
        pitch = key("pitch", SDLScancode.SDL_SCANCODE_V);
        roll = key("roll", SDLScancode.SDL_SCANCODE_N);
        bigger = key("bigger", SDLScancode.SDL_SCANCODE_EQUALS);
        smaller = key("smaller", SDLScancode.SDL_SCANCODE_MINUS);

        ClientTickEvents.END_CLIENT_TICK.register(this::tick);
        LevelRenderEvents.COLLECT_SUBMITS.register(ctx -> {
            if (PlacedModel.current != null) PlacedModel.current.render(ctx);
        });
        ClientPlayConnectionEvents.DISCONNECT.register((handler, mc) -> mc.execute(PlacedModel::remove));
    }

    private void tick(Minecraft mc) {
        if (mc.player == null) return;
        while (open.consumeClick()) mc.gui.setScreen(new DropScreen());

        PlacedModel m = PlacedModel.current;
        while (freeze.consumeClick()) {
            if (m == null) continue;
            m.frozen = !m.frozen;
            m.grabbed = false;
            say(mc, m.frozen ? "Model frozen" : "Model unfrozen");
        }
        while (grab.consumeClick()) {
            if (m == null) continue;
            if (m.frozen) say(mc, "Model is frozen. Unfreeze it first");
            else m.grabbed = !m.grabbed;
        }
        if (m == null || m.frozen || mc.gui.screen() != null) return;

        if (m.grabbed) {
            Vec3 target = mc.player.getEyePosition().add(mc.player.getLookAngle().scale(2 + m.size));
            m.pos = target.subtract(0, m.height() / 2, 0);
        }

        // movement is relative to where you're facing
        Vec3 ahead = Vec3.directionFromRotation(0, mc.player.getYRot());
        Vec3 side = new Vec3(-ahead.z, 0, ahead.x); // your right
        double step = 0.1;
        if (forward.isDown()) m.pos = m.pos.add(ahead.scale(step));
        if (back.isDown()) m.pos = m.pos.subtract(ahead.scale(step));
        if (right.isDown()) m.pos = m.pos.add(side.scale(step));
        if (left.isDown()) m.pos = m.pos.subtract(side.scale(step));
        if (up.isDown()) m.pos = m.pos.add(0, step, 0);
        if (down.isDown()) m.pos = m.pos.add(0, -step, 0);

        float turn = mc.hasShiftDown() ? -3 : 3;
        if (yaw.isDown()) m.yaw = (m.yaw + turn) % 360;
        if (pitch.isDown()) m.pitch = (m.pitch + turn) % 360;
        if (roll.isDown()) m.roll = (m.roll + turn) % 360;
        if (bigger.isDown()) m.size = Math.min(m.size * 1.03f, 64);
        if (smaller.isDown()) m.size = Math.max(m.size / 1.03f, 0.1f);
    }

    private static void say(Minecraft mc, String text) {
        mc.player.sendOverlayMessage(Component.literal(text));
    }
}
