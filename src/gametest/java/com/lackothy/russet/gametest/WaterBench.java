package com.lackothy.russet.gametest;

import com.lackothy.russet.video.VideoOptions;
import java.lang.management.ManagementFactory;
import java.lang.management.ThreadMXBean;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import mcopt.metal.GpuTimes;
import mcopt.metal.shade.Shade;
import mcopt.metal.shade.ShadeLive;
import mcopt.metal.shade.ShadeSettings;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.fabricmc.fabric.api.client.gametest.v1.screenshot.TestScreenshotOptions;
import net.minecraft.client.InactivityFpsLimit;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ParticleStatus;
import net.minecraft.world.level.biome.Biomes;
import org.lwjgl.sdl.SDLVideo;

final class WaterBench {

    private WaterBench() {
    }

    private static final long HIDDEN = SDLVideo.SDL_WINDOW_OCCLUDED | SDLVideo.SDL_WINDOW_HIDDEN | SDLVideo.SDL_WINDOW_MINIMIZED;
    private static final Path OUT = Path.of(System.getProperty("russet.screenshots", "russet-screenshots"));
    private static final List<String> VIEWS = List.of(System.getProperty("russet.tour.water.views", "level,above,fly").split(","));
    private static final List<String> CASES = List.of(System.getProperty("russet.tour.water.cases",
        "as set,no scene reflections,shaders off").replace('_', ' ').split(","));

    static void run(ClientGameTestContext context) {
        Object[] options = context.computeOnClient(mc -> new Object[] {mc.options.renderDistance().get(), mc.options.enableVsync().get(),
            mc.options.framerateLimit().get(), mc.options.inactivityFpsLimit().get(), VideoOptions.FIX_HIDDEN_WINDOW.on(),
            mc.options.biomeBlendRadius().get(), mc.options.mipmapLevels().get(), mc.options.particles().get(),
            mc.options.simulationDistance().get()});
        try (TestSingleplayerContext world = context.worldBuilder()
            .adjustSettings(settings -> settings.setWorldType(settings.getNormalPresetList().getFirst())).create()) {
            world.getServer().runCommand("time set noon");
            world.getServer().runCommand("weather clear");
            world.getServer().runCommand("gamerule advance_time false");
            world.getServer().runCommand("gamemode spectator @p");
            BlockPos sea = world.getServer().computeOnServer(server -> {
                var found = server.overworld().findClosestBiome3d(b -> b.is(Biomes.DEEP_OCEAN), server.overworld().getRespawnData().pos(), 6400,
                    32, 64);
                return found == null ? null : found.getFirst();
            });
            if (sea == null) {
                System.out.println("[Russet water] no deep ocean within 6400 blocks");
                return;
            }
            System.out.println("[Russet water] deep ocean at " + sea.toShortString() + "; shaders " + (Shade.on() ? "on" : "off")
                + ", far terrain " + mcopt.metal.lod.LodConfig.ENABLED + ", gpu times " + Boolean.getBoolean("mcopt.metal.gpuTimes"));
            world.getServer().runOnServer(server -> server.getPlayerList().setViewDistance(16));
            context.runOnClient(mc -> {
                mc.options.renderDistance().set(16);
                mc.options.broadcastOptions();
                mc.options.enableVsync().set(false);
                mc.options.framerateLimit().set(260);
                mc.options.inactivityFpsLimit().set(InactivityFpsLimit.MINIMIZED);
                VideoOptions.FIX_HIDDEN_WINDOW.set(false);
                mc.options.biomeBlendRadius().set(2);
                mc.options.mipmapLevels().set(4);
                mc.options.particles().set(ParticleStatus.ALL);
                mc.options.simulationDistance().set(5);
            });
            context.waitTicks(5);
            System.out.println("[Russet water] the server sends chunks " + world.getServer().computeOnServer(server ->
                Math.min(server.getPlayerList().getViewDistance(), server.getPlayerList().getPlayers().getFirst().requestedViewDistance()))
                + " out");
            context.getInput().resizeWindow(Integer.getInteger("russet.tour.water.width", 2400), Integer.getInteger("russet.tour.water.height", 1500));
            context.runOnClient(mc -> {
                SDLVideo.SDL_SetWindowAlwaysOnTop(mc.getWindow().handle(), true);
                SDLVideo.SDL_RaiseWindow(mc.getWindow().handle());
            });
            world.getServer().runCommand("tp @p " + sea.getX() + " 66 " + sea.getZ());
            chunks(context, world);
            view(context, world, "level", "tp @p " + sea.getX() + " 65 " + sea.getZ() + " 0 4");
            view(context, world, "above", "tp @p " + sea.getX() + " 108 " + sea.getZ() + " 0 25");
            fly(context, world, sea);
        } finally {
            context.runOnClient(mc -> {
                mc.options.renderDistance().set((Integer) options[0]);
                mc.options.enableVsync().set((Boolean) options[1]);
                mc.options.framerateLimit().set((Integer) options[2]);
                mc.options.inactivityFpsLimit().set((InactivityFpsLimit) options[3]);
                VideoOptions.FIX_HIDDEN_WINDOW.set((Boolean) options[4]);
                mc.options.biomeBlendRadius().set((Integer) options[5]);
                mc.options.mipmapLevels().set((Integer) options[6]);
                mc.options.particles().set((ParticleStatus) options[7]);
                mc.options.simulationDistance().set((Integer) options[8]);
                SDLVideo.SDL_SetWindowAlwaysOnTop(mc.getWindow().handle(), false);
            });
            reflections(true);
            shaders(context, true);
            context.getInput().resizeWindow(854, 480);
        }
    }

    private static void view(ClientGameTestContext context, TestSingleplayerContext world, String view, String tp) {
        if (!VIEWS.contains(view)) {
            return;
        }
        world.getServer().runCommand(tp);
        chunks(context, world);
        context.waitTicks(Integer.getInteger("russet.tour.water.settle", 600));
        int[] at = context.computeOnClient(mc -> new int[] {mc.player.getBlockX(), mc.player.getBlockZ()});
        for (String name : CASES) {
            switch (name) {
                case "as set" -> measure(context, view, name, () -> { });
                case "no scene reflections" -> {
                    if (Shade.on()) {
                        reflections(false);
                        measure(context, view, name, () -> { });
                        reflections(true);
                    }
                }
                case "no plants" -> {
                    for (int x = at[0] - 256; x < at[0] + 256; x += 28) {
                        for (int z = at[1] - 256; z < at[1] + 256; z += 28) {
                            for (String plant : List.of("kelp", "kelp_plant", "seagrass", "tall_seagrass")) {
                                world.getServer().runCommand(String.format(Locale.ROOT, "fill %d 24 %d %d 62 %d water replace %s", x, z, x + 27,
                                    z + 27, plant));
                            }
                        }
                    }
                    chunks(context, world);
                    context.waitTicks(200);
                    measure(context, view, name, () -> { });
                }
                case "shaders off" -> {
                    if (Shade.on() && shaders(context, false)) {
                        chunks(context, world);
                        measure(context, view, name, () -> { });
                        shaders(context, true);
                        chunks(context, world);
                    }
                }
                default -> {
                    if (name.startsWith("debug ") && Shade.on()) {
                        Shade.debugView = Integer.parseInt(name.substring(6).trim());
                        measure(context, view, name, () -> { });
                        Shade.debugView = Shade.DEBUG;
                    } else if (name.startsWith("set ")) {
                        Map<String, String> was = new HashMap<>();
                        for (String pair : name.substring(4).trim().split("\\+")) {
                            String[] kv = pair.split("=", 2);
                            was.put(kv[0], System.getProperty(kv[0]));
                            System.setProperty(kv[0], kv[1]);
                        }
                        ShadeSettings.sync();
                        context.waitTicks(40);
                        measure(context, view, name, () -> { });
                        was.forEach((k, v) -> {
                            if (v == null) System.clearProperty(k);
                            else System.setProperty(k, v);
                        });
                        ShadeSettings.sync();
                    } else if (name.startsWith("resolution ") && Shade.on()) {
                        String was = System.getProperty("mcopt.shade.resolution", "auto");
                        System.setProperty("mcopt.shade.resolution", name.substring(11).trim());
                        context.waitTicks(100);
                        measure(context, view, name, () -> { });
                        System.setProperty("mcopt.shade.resolution", was);
                    } else {
                        System.out.println("[Russet water] no case " + name);
                    }
                }
            }
        }
    }

    private static void fly(ClientGameTestContext context, TestSingleplayerContext world, BlockPos sea) {
        if (!VIEWS.contains("fly")) {
            return;
        }
        String start = "tp @p " + (sea.getX() - 150) + " 88 " + sea.getZ() + " -90 15";
        Runnable step = () -> world.getServer().runCommand("tp @p ~1 ~ ~");
        for (String name : List.of("new terrain", "as set", "shaders off")) {
            if (name.equals("shaders off") && !(CASES.contains(name) && Shade.on() && shaders(context, false))) {
                continue;
            }
            world.getServer().runCommand(start);
            chunks(context, world);
            context.waitTicks(Integer.getInteger("russet.tour.water.settle", 600) / 3);
            measure(context, "fly", name, step);
            if (name.equals("shaders off")) {
                shaders(context, true);
            }
        }
    }

    private static void reflections(boolean on) {
        System.setProperty(ShadeSettings.SSR, Boolean.toString(on));
        ShadeSettings.sync();
    }

    private static boolean shaders(ClientGameTestContext context, boolean on) {
        if (Shade.on() == on) {
            return true;
        }
        boolean switched = context.computeOnClient(mc -> ShadeLive.set(on));
        if (!switched) {
            System.out.println("[Russet water] the shaders can't be switched " + (on ? "on" : "off") + " while the game runs");
            return false;
        }
        for (int i = 0; i < 600 && Shade.on() != on; i++) {
            context.waitTick();
        }
        context.waitTicks(100);
        return Shade.on() == on;
    }

    private static void chunks(ClientGameTestContext context, TestSingleplayerContext world) {
        try {
            world.getConnection().waitForChunksRender(1200);
        } catch (AssertionError e) {
            System.out.println("[Russet water] chunks still rendering after a minute");
        }
    }

    private static int measured;

    private static void measure(ClientGameTestContext context, String view, String name, Runnable tick) {
        context.waitTicks(40);
        int ticks = Integer.getInteger("russet.tour.water.measure", 200), hidden = 0;
        ThreadMXBean threads = ManagementFactory.getThreadMXBean();
        var os = (com.sun.management.OperatingSystemMXBean) ManagementFactory.getOperatingSystemMXBean();
        long render0 = context.computeOnClient(mc -> threads.getCurrentThreadCpuTime()), process0 = os.getProcessCpuTime();
        long fps = 0, start = System.currentTimeMillis(), nano0 = System.nanoTime();
        System.setProperty("mcopt.metal.tracePhase", "water-" + view + "-" + name.replace(' ', '-') + "-" + ++measured + "-case");
        for (int i = 0; i < ticks; i++) {
            tick.run();
            context.waitTick();
            fps += context.computeOnClient(mc -> mc.getFps());
            if (context.computeOnClient(mc -> (SDLVideo.SDL_GetWindowFlags(mc.getWindow().handle()) & HIDDEN) != 0)) {
                hidden++;
            }
        }
        System.clearProperty("mcopt.metal.tracePhase");
        long end = System.currentTimeMillis(), nano1 = System.nanoTime(), wall = Math.max(1, end - start);
        long render = context.computeOnClient(mc -> threads.getCurrentThreadCpuTime()) - render0;
        double frames = Math.max(1, fps / (double) ticks * wall / 1000.0);
        System.out.printf("[Russet water] case %s / %s: %d fps (window hidden %d of %d ticks); render thread %.1f ms CPU a frame, the game %.1f "
                + "cores%s%n", view, name, fps / ticks, hidden, ticks, render / 1e6 / frames, (os.getProcessCpuTime() - process0) / 1e6 / wall,
            gpu(nano0, nano1));
        context.takeScreenshot(TestScreenshotOptions.of("water-" + view + "-" + name.replace(' ', '-')).disableCounterPrefix()
            .withDestinationDir(OUT));
    }

    private static String gpu(long from, long to) {
        if (!Boolean.getBoolean("mcopt.metal.gpuTimes")) {
            return "";
        }
        Map<String, Map<String, Object>> phases = new LinkedHashMap<>();
        Map<String, Object> phase = new LinkedHashMap<>();
        phase.put("nanoRange", new long[] {from, to});
        phases.put("case", phase);
        GpuTimes.snapshot(phases);
        if (!(phase.get("gpuFrames") instanceof Map<?, ?> frames) || !(frames.get("gpuStartNs") instanceof long[] starts)
            || !(frames.get("gpuEndNs") instanceof long[] ends) || starts.length == 0) {
            return "; no GPU times";
        }
        long busy = 0, worst = 0;
        int n = 0;
        for (int i = 0; i < starts.length; i++) {
            if (starts[i] > 0 && ends[i] > starts[i]) {
                busy += ends[i] - starts[i];
                worst = Math.max(worst, ends[i] - starts[i]);
                n++;
            }
        }
        return String.format("; GPU %.2f ms a command buffer (%d, worst %.1f), busy %.0f%% of the time", busy / 1e6 / Math.max(n, 1), n,
            worst / 1e6, busy * 100.0 / Math.max(1, to - from));
    }
}
