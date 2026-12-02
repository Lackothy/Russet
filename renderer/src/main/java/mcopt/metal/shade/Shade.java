// Modified for Russet: the frame presents as without the shaders (no present queue of their own), since Metal's vsync is always on; loaded with Metal's full renderer and switched on and off while the game runs (INSTALLED, AT_START, on, wanted: ShadeLive); the preset and the
// settings that were read only at start are read again as a reload's pipelines go in (reread: ShadeLive.reconfigure).
/*
 * Copyright 2026 mcopt-shade contributors
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package mcopt.metal.shade;

public final class Shade {
	private static final boolean METAL = Boolean.parseBoolean(System.getProperty("mcopt.metal", "true"));
	/** Russet: the shaders were on when the game started (mcopt.shade=true), with the Metal backend not turned off. */
	public static final boolean AT_START = Boolean.getBoolean("mcopt.shade") && METAL;
	public static final boolean INSTALLED = AT_START || METAL && mcopt.metal.Switch.ON && !"false".equals(System.getProperty("mcopt.shade.live"));
	public static final boolean SHADOWS = INSTALLED && Boolean.parseBoolean(System.getProperty("mcopt.shade.shadows", "true"));
	public static final int DEBUG = Integer.getInteger("mcopt.shade.debug", 0);
	/** Russet: the debug view drawn now, DEBUG unless a measurement changes it while the game runs (WaterBench's priced cases). */
	public static volatile int debugView = DEBUG;
	public static final String PRESET_DEFAULT = "balanced";
	public static volatile int TIER = tier(System.getProperty("mcopt.shade.preset", PRESET_DEFAULT));
	public static volatile String PRESET = new String[] {"performance", "balanced", "quality", "ultra"}[TIER];

	private static int tier(String name) {
		return switch (name.trim().toLowerCase(java.util.Locale.ROOT)) {
			case "performance", "p" -> 0;
			case "balanced", "b" -> 1;
			case "quality", "q" -> 2;
			case "ultra", "u" -> 3;
			default -> {
				System.out.println("[mcopt] shade: unknown mcopt.shade.preset '" + name + "', using " + PRESET_DEFAULT);
				yield tier(PRESET_DEFAULT);
			}
		};
	}
	public static synchronized void reread() {
		TIER = tier(System.getProperty("mcopt.shade.preset", PRESET_DEFAULT));
		PRESET = new String[] {"performance", "balanced", "quality", "ultra"}[TIER];
		ShadeConfig.reread();
		mcopt.metal.shade.taa.TaaConfig.reread();
		mcopt.metal.shade.weather.ShadeWeather.reread();
		mcopt.metal.shade.shadow.ShadowConfig.reread();
		mcopt.metal.shade.water.ShadeWater.reread();
		mcopt.metal.shade.clouds.CloudConfig.reread();
		mcopt.metal.shade.light.DynLightConfig.reread();
		ShadeEntity.reread();
		mcopt.metal.MetalBridge.rereadMathMode();
		ShadePost.reread();
		mcopt.metal.shade.terrain.ShadeTerrain.reread();
		System.out.println("[mcopt] shade: settings read again: preset " + PRESET);
	}

	public static final float SUN_TILT = ShadeSky.SUN_TILT;

	public static void celestial(double angle, double[] out) {
		ShadeSky.celestial(angle, out);
	}

	private static volatile boolean faceShadeOff = AT_START;
	private static boolean initialized;
	/** Russet: the hooks run (on), and what is compiled and loaded is for the shaders (wanted: ahead of on while a switch's reload runs). */
	private static volatile boolean on = AT_START, wanted = AT_START;

	private Shade() {
	}

	public static synchronized void init() {
		if (initialized || !INSTALLED) return;
		initialized = true;
		ShadeMsl.register();
		mcopt.metal.MetalShaderRegistry.setActive(AT_START);
		if (!AT_START) {
			System.out.println("[mcopt] shade: native shading loaded, off until switched on");
			return;
		}
		// Russet: no present queue (theirs was presentQueue=acquire, for the 1% lows with vsync off). Metal's vsync is always on
		// in Russet, and with the drawable acquired on the present side the render thread never waited for the screen: on the
		// Air (60 Hz, 2026-11-28, ScreenTiming with the shaders) it drew ~700 frames a second to show 60, and with the cap
		// above the refresh rate 159 refreshes in 7.3 s showed a frame again. Without it: 60 drawn, 2 repeated.
		// (1.1.1, macOS 27) VSync off: the paced presents (one per refresh) still wait for a vblank, as with VSync. Without display
		// sync a present that goes direct to the display (fullscreen) can land mid-scanout (tearing), and on the 120 Hz panel
		// paced presents reached the screen in pairs (MetalSurface.PACE_SYNC). The game still renders every frame. And the
		// refresh grid follows the display the window is on (MetalSurface.PACE_FOLLOW).
		if (System.getProperty("mcopt.metal.paceSync") == null) System.setProperty("mcopt.metal.paceSync", "true");
		if (System.getProperty("mcopt.metal.paceFollow") == null) System.setProperty("mcopt.metal.paceFollow", "true");
		if (System.getProperty("mcopt.metal.paceMinRatio") == null) System.setProperty("mcopt.metal.paceMinRatio", "0.55");
		if (System.getProperty("mcopt.metal.presentFreshAcquire") == null) System.setProperty("mcopt.metal.presentFreshAcquire", "true");
		System.out.println("[mcopt] shade: native shading on (shadows " + SHADOWS + ", " + mcopt.metal.shade.shadow.ShadowConfig.RES + " px, "
			+ mcopt.metal.shade.shadow.ShadowConfig.DIST + " blocks"
			+ (DEBUG != 0 ? ", debug view " + DEBUG : "") + ")");
	}

	/** Russet: whether the shaders draw now, every hook's gate: on at start, or switched on since (ShadeLive). */
	public static boolean on() {
		return on;
	}

	/** Russet: whether what is compiled and loaded now is for the shaders (ShadeLive sets it before the reload, on after it). */
	public static boolean wanted() {
		return wanted;
	}

	static void setWanted(boolean value) {
		wanted = value;
	}

	static void setOn(boolean value) {
		on = value;
	}

	public static boolean faceShadeOff() {
		return faceShadeOff;
	}

	public static void setFaceShadeOff(boolean off) {
		if (faceShadeOff == off) return;
		faceShadeOff = off;
		ShadeFrameUpdater.rebuildChunks();
	}

	public static ShadeFrame frame() {
		return ShadeFrameUpdater.FRAME;
	}
}
