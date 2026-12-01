package mcopt.metal.shade;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import mcopt.metal.DhCompat;
import mcopt.metal.MetalShaderRegistry;
import mcopt.metal.lod.LodConfig;
import mcopt.metal.own.OwnTerrain;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.LoadingOverlay;

public final class ShadeLive {

	private ShadeLive() {
	}

	public static boolean canSwitch(boolean on) {
		return Shade.INSTALLED && (!on || !(ShadeConfig.HDR && LodConfig.ENABLED) && (Shade.AT_START || !DhCompat.loaded()));
	}

	public static synchronized boolean set(boolean on) {
		if (!canSwitch(on)) return false;
		if (Shade.wanted() == on) return true;
		Shade.setWanted(on);
		MetalShaderRegistry.setActive(on);
		if (on) ShadeCompile.startLater();
		OwnTerrain terrain = OwnTerrain.get();
		if (terrain != null) terrain.prepareShading(on);
		System.out.println("[mcopt] shade: switching the shaders " + (on ? "on" : "off") + ": reloading resources");
		Minecraft.getInstance().reloadResourcePacks();
		return true;
	}

	public static synchronized void reconfigure() {
		if (!Shade.INSTALLED) return;
		Shade.reread();
		reload();
	}

	public static synchronized void reload() {
		if (!Shade.INSTALLED || !Shade.wanted()) return;
		Minecraft mc = Minecraft.getInstance();
		if (mc.gui.overlay() instanceof LoadingOverlay) return;
		System.out.println("[mcopt] shade: settings changed: reloading resources");
		mc.reloadResourcePacks();
	}

	public static void later(Runnable free) {
		CompletableFuture.runAsync(free, CompletableFuture.delayedExecutor(3, TimeUnit.SECONDS, Minecraft.getInstance()));
	}

	public static void applied() {
		boolean on = Shade.wanted();
		if (Shade.on() == on) return;
		OwnTerrain terrain = OwnTerrain.get();
		if (terrain != null) terrain.shading(on);
		Shade.setOn(on);
		Shade.setFaceShadeOff(on);
		ShadeOutput.switched();
		System.out.println("[mcopt] shade: the shaders are " + (on ? "on" : "off"));
	}
}
