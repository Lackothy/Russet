package com.lackothy.russet.gametest;

import com.lackothy.russet.pack.RussetPack;
import com.lackothy.russet.video.VideoOptions;
import mcopt.metal.lod.LodConfig;
import mcopt.metal.shade.Shade;
import mcopt.metal.shade.ShadeDiag;
import mcopt.metal.shade.ShadeLive;
import mcopt.metal.shade.ShadeOptions;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.fabricmc.fabric.api.client.gametest.v1.screenshot.TestScreenshotOptions;
import net.minecraft.client.InactivityFpsLimit;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.tags.FluidTags;
import net.minecraft.world.level.levelgen.Heightmap;
import org.lwjgl.sdl.SDLVideo;

import java.lang.management.ManagementFactory;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

final class LookScene {

    private LookScene() {
    }

    private static void russetPack(ClientGameTestContext context, boolean on) {
        context.waitFor(mc -> mc.gui.overlay() == null && (on || mc.getResourcePackRepository().getSelectedIds().contains(RussetPack.ID)), 1200);
        context.runOnClient(mc -> RussetPack.choose(on));
        context.waitTicks(5);
        context.waitFor(mc -> mc.gui.overlay() == null, 1200);
        System.out.println("[Russet look] the Russet Pack " + (on ? "on" : "off"));
    }

    private static final int SETTLE = Integer.getInteger("russet.tour.look.settle", 80);
    private static final Set<String> VIEWS = new HashSet<>(Arrays.asList(System.getProperty("russet.tour.look.views", "").split(",")));
    static {
        VIEWS.remove("");
    }
    private static final int FPS = Integer.getInteger("russet.tour.look.fps", 0);
    private static final int FLIGHT = Integer.getInteger("russet.tour.look.flight", 0);
    private static final Set<String> SEEN = new HashSet<>();

    static void run(ClientGameTestContext context, Path out) {
        Map<String, Map<String, String>> variants = variants(System.getProperty("russet.tour.look.variants", "base"));
        Object[] options = context.computeOnClient(mc -> new Object[] {mc.options.renderDistance().get(), mc.options.inactivityFpsLimit().get(),
            VideoOptions.FIX_HIDDEN_WINDOW.on(), mc.options.enableVsync().get(), mc.options.framerateLimit().get()});
        String[] size = System.getProperty("russet.tour.look.size", "1920x1080").split("x");
        context.getInput().resizeWindow(Integer.parseInt(size[0]), Integer.parseInt(size[1]));
        String seed = System.getProperty("russet.tour.look.seed");
        try (TestSingleplayerContext world = context.worldBuilder().setUseConsistentSettings(seed == null)
            .adjustSettings(settings -> {
                settings.setWorldType(settings.getNormalPresetList().getFirst());
                if (seed != null) settings.setSeed(seed);
            }).create()) {
            context.runOnClient(mc -> {
                mc.options.renderDistance().set(Integer.getInteger("russet.tour.look.distance", 8));
                mc.options.broadcastOptions();
                if (FPS > 0) {
                    mc.options.enableVsync().set(false);
                    mc.options.framerateLimit().set(260);
                    SDLVideo.SDL_SetWindowAlwaysOnTop(mc.getWindow().handle(), true);
                    SDLVideo.SDL_RaiseWindow(mc.getWindow().handle());
                }
                mc.options.inactivityFpsLimit().set(InactivityFpsLimit.MINIMIZED);
                VideoOptions.FIX_HIDDEN_WINDOW.set(false);
            });
            int distance = Integer.getInteger("russet.tour.look.distance", 8);
            world.getServer().runOnServer(server -> server.getPlayerList().setViewDistance(distance));
            context.waitTicks(5);
            System.out.println("[Russet look] the server sends chunks " + world.getServer().computeOnServer(server ->
                Math.min(server.getPlayerList().getViewDistance(), server.getPlayerList().getPlayers().getFirst().requestedViewDistance()))
                + " out");
            world.getServer().runCommand("weather clear 1000000");
            world.getServer().runCommand("gamemode spectator @p");
            int[] start = context.computeOnClient(mc -> new int[] {mc.player.getBlockX(), mc.player.getBlockZ()});
            String high = start[0] + ".5 110 " + start[1] + ".5", higher = start[0] + ".5 210 " + start[1] + ".5";
            world.getServer().runCommand("tp @p " + high + " 0 12");
            chunks(world);
            double[] shore = context.computeOnClient(LookScene::shore);
            String ground = String.format(Locale.ROOT, "%.1f %d %.1f", shore[0], (int) shore[1], shore[2]);
            float sea = (float) shore[3];
            for (int z = -6; z <= 6; z += 6) {
                for (int x = -6; x <= 6; x += 6) {
                    if (x == 0 && z == 0) {
                        continue;
                    }
                    world.getServer().runCommand(String.format(Locale.ROOT,
                        "execute positioned %.1f 0 %.1f positioned over motion_blocking_no_leaves run setblock ~ ~ ~ torch", shore[0] + x, shore[2] + z));
                }
            }
            boolean packOff = Boolean.getBoolean("russet.tour.look.packOff");
            if (packOff) {
                russetPack(context, false);
            }
            for (Map.Entry<String, Map<String, String>> variant : variants.entrySet()) {
                Map<String, String> saved = new LinkedHashMap<>();
                variant.getValue().forEach((key, value) -> {
                    saved.put(key, System.getProperty(key));
                    System.setProperty(key, value);
                });
                farSettings(variant.getValue());
                rebuilt(context, variant.getValue());
                views(context, world, out, "look-" + variant.getKey(), high, higher, ground, sea);
                saved.forEach((key, value) -> {
                    if (value == null) {
                        System.clearProperty(key);
                    } else {
                        System.setProperty(key, value);
                    }
                });
                farSettings(variant.getValue());
                rebuilt(context, variant.getValue());
                System.out.println("[Russet look] " + variant.getKey() + " done");
            }
            if (packOff) {
                russetPack(context, true);
            }
            if (Boolean.getBoolean("russet.tour.look.live")) {
                boolean started = context.computeOnClient(mc -> Shade.on());
                for (boolean on : new boolean[] {!started, started}) {
                    switchShaders(context, on);
                    views(context, world, out, "look-live-" + (on ? "on" : "off"), high, higher, ground, sea);
                }
            }
            if (FLIGHT > 0) {
                flight(context, world, higher);
            }
        } finally {
            context.runOnClient(mc -> {
                mc.options.renderDistance().set((Integer) options[0]);
                mc.options.inactivityFpsLimit().set((InactivityFpsLimit) options[1]);
                VideoOptions.FIX_HIDDEN_WINDOW.set((Boolean) options[2]);
                mc.options.enableVsync().set((Boolean) options[3]);
                mc.options.framerateLimit().set((Integer) options[4]);
                if (FPS > 0) SDLVideo.SDL_SetWindowAlwaysOnTop(mc.getWindow().handle(), false);
            });
            context.getInput().resizeWindow(854, 480);
        }
    }

    private static void views(ClientGameTestContext context, TestSingleplayerContext world, Path out, String name, String high, String higher,
                              String ground, float sea) {
        String at = System.getProperty("russet.tour.look.at");
        if (at != null) {
            String[] places = at.split("/");
            for (int i = 0; i < places.length; i++) {
                view(context, world, out, "noon", places[i].replace(',', ' '), name + "-at" + (i == 0 ? "" : Integer.toString(i + 1)));
            }
        }
        view(context, world, out, "noon", high + " 0 12", name + "-noon-coast");
        view(context, world, out, "noon", higher + " 0 30", name + "-noon-high");
        view(context, world, out, "12400", high + " 90 6", name + "-sunset-coast");
        view(context, world, out, "noon", ground + " " + sea + " 3", name + "-noon-shore");
        view(context, world, out, "noon", ground + " " + (sea + 180) + " 3", name + "-noon-land");
        view(context, world, out, "12400", ground + " " + sea + " 3", name + "-sunset-shore");
        view(context, world, out, "18000", ground + " " + (sea + 180) + " 3", name + "-night-land");
        view(context, world, out, "13200", higher + " 90 20", name + "-dusk-high");
        view(context, world, out, "18000", higher + " 0 20", name + "-night-high");
        if (Boolean.getBoolean("russet.tour.look.dims")) {
            dims(context, world, out, name);
        }
    }

    private static void dims(ClientGameTestContext context, TestSingleplayerContext world, Path out, String name) {
        if (!VIEWS.isEmpty() && VIEWS.stream().noneMatch(v -> v.startsWith("nether") || v.startsWith("end"))) {
            return;
        }
        world.getServer().runCommand("execute in minecraft:the_nether run tp @p 0.5 45 0.5");
        context.waitFor(mc -> mc.level != null && mc.level.dimensionType().skybox() != net.minecraft.world.level.dimension.DimensionType.Skybox.OVERWORLD, 20 * 60);
        chunks(world);
        int[] open = context.computeOnClient(LookScene::lavaSea);
        String over = open[0] + ".5 " + open[1] + " " + open[2] + ".5";
        view(context, world, out, "minecraft:the_nether", over + " 0 0", name + "-nether-open");
        view(context, world, out, "minecraft:the_nether", over + " 90 35", name + "-nether-down");
        world.getServer().runCommand("execute in minecraft:the_end run tp @p 70.5 85 70.5");
        context.waitFor(mc -> mc.level != null && mc.level.dimensionType().skybox() == net.minecraft.world.level.dimension.DimensionType.Skybox.END, 20 * 60);
        chunks(world);
        view(context, world, out, "minecraft:the_end", "70.5 85 70.5 135 12", name + "-end-island");
        view(context, world, out, "minecraft:the_end", "70.5 85 70.5 -45 -25", name + "-end-sky");
        view(context, world, out, "minecraft:the_end", "150.5 70 0.5 -90 40", name + "-end-void");
        world.getServer().runCommand("execute in minecraft:overworld run tp @p 0.5 110 0.5");
        context.waitFor(mc -> mc.level != null && mc.level.dimensionType().skybox() == net.minecraft.world.level.dimension.DimensionType.Skybox.OVERWORLD, 20 * 60);
        SEEN.clear();
    }

    private static int[] lavaSea(Minecraft mc) {
        ClientLevel level = mc.level;
        int x0 = mc.player.getBlockX(), z0 = mc.player.getBlockZ();
        for (int r = 0; r <= 64; r += 4) {
            for (int dx = -r; dx <= r; dx += 4) {
                for (int dz = -r; dz <= r; dz += 4) {
                    if (Math.max(Math.abs(dx), Math.abs(dz)) != r) {
                        continue;
                    }
                    int x = x0 + dx, z = z0 + dz;
                    boolean open = level.getFluidState(new BlockPos(x, 31, z)).is(FluidTags.LAVA);
                    for (int y = 33; open && y <= 60; y += 3) {
                        open = level.getBlockState(new BlockPos(x, y, z)).isAir();
                    }
                    if (open) {
                        return new int[] {x, 45, z};
                    }
                }
            }
        }
        System.out.println("[Russet look] no open lava sea near the player in the Nether");
        return new int[] {x0, 45, z0};
    }

    private static void flight(ClientGameTestContext context, TestSingleplayerContext world, String higher) {
        String at = System.getProperty("russet.tour.look.at");
        String from = at != null ? at.split("/")[0].replace(',', ' ') : higher + " 0 30";
        float yaw = Float.parseFloat(from.split(" ")[3]);
        world.getServer().runCommand("time set noon");
        world.getServer().runCommand("tp @p " + from);
        context.waitTicks(SETTLE);
        double[] p = context.computeOnClient(mc -> new double[] {mc.player.getX(), mc.player.getY(), mc.player.getZ()});
        double dx = -Math.sin(Math.toRadians(yaw)) * 1.1, dz = Math.cos(Math.toRadians(yaw)) * 1.1;
        System.setProperty("mcopt.metal.tracePhase", "flight");
        for (int t = 0; t < FLIGHT; t += 100) {
            long start = System.nanoTime();
            double[] a = context.computeOnClient(mc -> flightTotals());
            for (int i = t; i < Math.min(t + 100, FLIGHT); i++) {
                double x = p[0] + dx * (i + 1), z = p[2] + dz * (i + 1);
                context.runOnClient(mc -> mc.player.setPos(x, p[1], z));
                context.waitTick();
            }
            double[] b = context.computeOnClient(mc -> flightTotals());
            double frames = b[2] - a[2];
            System.out.println(String.format(Locale.ROOT, "[Russet look] flight %d-%d s: %.0f fps, %.0f hitches > 50 ms, GPU %s, render thread %.1f ms a frame",
                t / 20, Math.min(t + 100, FLIGHT) / 20, frames / ((System.nanoTime() - start) / 1e9), b[3] - a[3],
                b[1] > a[1] ? String.format(Locale.ROOT, "%.1f ms", (b[0] - a[0]) * 1e3 / (b[1] - a[1])) : "-", (b[4] - a[4]) / 1e6 / Math.max(frames, 1)));
        }
        System.clearProperty("mcopt.metal.tracePhase");
    }

    private static void farSettings(Map<String, String> variant) {
        if (variant.keySet().stream().noneMatch(key -> key.startsWith("mcopt.lod."))) {
            return;
        }
        LodConfig.GRAIN = Float.parseFloat(System.getProperty("mcopt.lod.grain", "0.15"));
        LodConfig.FAR_SHADE = Float.parseFloat(System.getProperty("mcopt.lod.farShade", "0.6"));
        LodConfig.WATER_UNDER = Boolean.parseBoolean(System.getProperty("mcopt.lod.waterUnder", "true"));
        LodConfig.GLOW = Boolean.getBoolean("mcopt.lod.glow");
        LodConfig.QUALITY_DISTANCE = Integer.getInteger("mcopt.lod.qualityDistance", 512);
    }

    private static void rebuilt(ClientGameTestContext context, Map<String, String> variant) {
        boolean reload = variant.containsKey(ShadeOptions.PRESET.key) || ShadeOptions.PAGES.stream()
            .flatMap(page -> page.options().stream()).anyMatch(option -> option.needs() == 1 && variant.containsKey(option.key));
        if (!reload) {
            return;
        }
        long start = System.nanoTime();
        context.runOnClient(mc -> ShadeLive.reconfigure());
        context.waitTicks(2);
        context.waitFor(mc -> mc.gui.overlay() == null, 20 * 180);
        System.out.println(String.format(Locale.ROOT, "[Russet look] shaders rebuilt for %s in %.1f s", variant, (System.nanoTime() - start) / 1e9));
    }

    private static double[] flightTotals() {
        double[] d = ShadeDiag.totals();
        return new double[] {d[0], d[1], d[2], d[3], ManagementFactory.getThreadMXBean().getCurrentThreadCpuTime()};
    }

    private static void switchShaders(ClientGameTestContext context, boolean on) {
        long start = System.nanoTime();
        if (!context.computeOnClient(mc -> ShadeLive.set(on))) {
            throw new AssertionError("the shaders couldn't be switched " + (on ? "on" : "off") + " while the game runs");
        }
        context.waitFor(mc -> Shade.on() == on && mc.gui.overlay() == null, 20 * 180);
        System.out.println(String.format(Locale.ROOT, "[Russet look] shaders switched %s in %.1f s", on ? "on" : "off", (System.nanoTime() - start) / 1e9));
    }

    private static void view(ClientGameTestContext context, TestSingleplayerContext world, Path out, String time, String at, String name) {
        if (!VIEWS.isEmpty() && VIEWS.stream().noneMatch(v -> name.endsWith("-" + v))) {
            return;
        }
        if (time.startsWith("minecraft:")) {
            world.getServer().runCommand("execute in " + time + " run tp @p " + at);
        } else {
            world.getServer().runCommand("time set " + time);
            world.getServer().runCommand("tp @p " + at);
        }
        if (SEEN.add(at.substring(0, at.lastIndexOf(' ', at.lastIndexOf(' ') - 1)))) {
            chunks(world);
        }
        context.waitTicks(SETTLE);
        if (Boolean.getBoolean("russet.tour.look.passLog")) {
            System.setProperty("mcopt.shade.passLog", name);
            context.waitTicks(2);
        }
        context.runOnClient(mc -> mc.gui.hud.getChat().clearMessages(false));
        context.takeScreenshot(TestScreenshotOptions.of(name).disableCounterPrefix().withDestinationDir(out));
        if (FPS > 0) {
            long fps = 0;
            System.setProperty("mcopt.metal.tracePhase", name);
            double[] gpu0 = context.computeOnClient(mc -> ShadeDiag.totals());
            for (int i = 0; i < FPS; i++) {
                context.waitTick();
                fps += context.computeOnClient(Minecraft::getFps);
            }
            double[] gpu1 = context.computeOnClient(mc -> ShadeDiag.totals());
            System.clearProperty("mcopt.metal.tracePhase");
            System.out.println("[Russet look] fps " + name + ": " + fps / FPS + (gpu1[1] > gpu0[1]
                ? String.format(Locale.ROOT, ", GPU %.2f ms a frame", (gpu1[0] - gpu0[0]) * 1e3 / (gpu1[1] - gpu0[1])) : ""));
        }
    }

    private static void chunks(TestSingleplayerContext world) {
        try {
            world.getConnection().waitForChunksRender(300);
        } catch (AssertionError e) {
            System.out.println("[Russet look] chunks still rendering after 15 s");
        }
    }

    private static double[] shore(Minecraft mc) {
        ClientLevel level = mc.level;
        int x0 = mc.player.getBlockX();
        int z0 = mc.player.getBlockZ();
        for (int r = 16; r <= 100; r += 2) {
            for (int a = 0; a < 90; a++) {
                double angle = a * Math.PI * 2 / 90;
                double dx = Math.sin(angle);
                double dz = Math.cos(angle);
                if (water(level, x0, z0, dx, dz, r) && water(level, x0, z0, dx, dz, r + 6) && water(level, x0, z0, dx, dz, r + 12)) {
                    int x = x0 + (int) Math.round(dx * (r - 14));
                    int z = z0 + (int) Math.round(dz * (r - 14));
                    return new double[] {x + 0.5, level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, x, z), z + 0.5, -Math.toDegrees(angle)};
                }
            }
        }
        return new double[] {x0 + 0.5, level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, x0, z0), z0 + 0.5, 0};
    }

    private static boolean water(ClientLevel level, int x0, int z0, double dx, double dz, int r) {
        int x = x0 + (int) Math.round(dx * r);
        int z = z0 + (int) Math.round(dz * r);
        return level.getFluidState(new BlockPos(x, level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, x, z) - 1, z)).is(FluidTags.WATER);
    }

    private static Map<String, Map<String, String>> variants(String text) {
        Map<String, Map<String, String>> variants = new LinkedHashMap<>();
        for (String variant : text.split(";")) {
            String[] named = variant.split(":", 2);
            Map<String, String> properties = new LinkedHashMap<>();
            if (named.length > 1) {
                for (String pair : named[1].split(",")) {
                    String[] kv = pair.split("=", 2);
                    properties.put(kv[0].trim(), kv[1].trim());
                }
            }
            variants.put(named[0].trim(), properties);
        }
        return variants;
    }
}
