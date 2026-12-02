// Modified for Russet: follows Shade.INSTALLED (the shaders loaded, as they can be switched while the game runs) where it read Shade.ENABLED;
// no Storybook look to make clouds blocky; the preset's defaults read again with it (reread).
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
package mcopt.metal.shade.clouds;

import mcopt.metal.shade.Live;
import mcopt.metal.shade.Shade;

public final class CloudConfig {
	private static volatile int TIER = Shade.TIER;
	public static final boolean M33 = flag("mcopt.shade.clouds.m33", true);
	public static final boolean ENABLED = Shade.INSTALLED && flag("mcopt.shade.clouds", true) && flag("mcopt.shade.hdr", true)
		&& !Boolean.parseBoolean(System.getProperty("mcopt.lod", "false"));
	public static volatile float SCALE = clamp(floatProperty("mcopt.shade.clouds.scale", new float[] {0.4f, 0.45f, 0.5f, 0.67f}[TIER]), 0.2f, 1f);
	public static volatile int CHECKER = clampInt(Integer.getInteger("mcopt.shade.clouds.checker", new int[] {3, 3, 2, 2}[TIER]), 1, 4);
	public static final int CHECKER_ALT = clampInt(Integer.getInteger("mcopt.shade.clouds.checkerAlt", 4), 1, 4);
	public static volatile int STEPS = clampInt(Integer.getInteger("mcopt.shade.clouds.steps", new int[] {20, 20, 40, 56}[TIER]), 6, 128);
	public static volatile int LIGHT_STEPS = clampInt(Integer.getInteger("mcopt.shade.clouds.lightSteps", new int[] {3, 3, 4, 5}[TIER]), 1, 8);
	public static final boolean SHADOWS = flag("mcopt.shade.clouds.shadows", true);
	public static final float SHADOW_STRENGTH = clamp(floatProperty("mcopt.shade.clouds.shadowStrength", 0.8f), 0f, 1f);
	public static final float SHADOW_EXTENT = clamp(floatProperty("mcopt.shade.clouds.shadowExtent", 1024f), 256f, 4096f);
	public static final boolean DOME = flag("mcopt.shade.clouds.dome", true);
	public static volatile int DOME_STEPS = clampInt(Integer.getInteger("mcopt.shade.clouds.domeSteps", new int[] {8, 10, 12, 16}[TIER]), 4, 64);
	public static final int DOME_W = 256, DOME_H = 128;
	public static volatile int DOME_EVERY = Integer.getInteger("mcopt.shade.clouds.domeEvery", TIER <= 1 ? 8 : 4) >= 8 ? 8 : 4;
	public static final boolean CIRRUS = flag("mcopt.shade.clouds.cirrus", true);
	public static final boolean BLOCKY = System.getProperty("mcopt.shade.clouds.style", "volumetric").trim().equalsIgnoreCase("blocky");
	public static final float BLOCK_THICKNESS = clamp(floatProperty("mcopt.shade.clouds.blockThickness", 8f), 2f, 64f);
	public static final float VANILLA_THICKNESS = clamp(floatProperty("mcopt.shade.clouds.blockThickness", 4f), 2f, 64f);
	public static final float BASE = floatProperty("mcopt.shade.clouds.base", Float.NaN);
	public static final float THICKNESS = clamp(floatProperty("mcopt.shade.clouds.thickness", 150f), 20f, 600f);
	public static final float CIRRUS_ABOVE = clamp(floatProperty("mcopt.shade.clouds.cirrusAbove", 900f), 100f, 4000f);
	public static final float COVERAGE = floatProperty("mcopt.shade.clouds.coverage", -1f);
	public static final float TYPE = floatProperty("mcopt.shade.clouds.type", -1f);
	public static final float WIND = Math.max(0f, floatProperty("mcopt.shade.clouds.wind", 1f));
	public static final float NOISE_DRIFT = clamp(floatProperty("mcopt.shade.clouds.noiseDrift", 0.82f), 0f, 2f);
	public static final long SEED = Long.getLong("mcopt.shade.clouds.seed", 0L);
	public static final float DENSITY = clamp(floatProperty("mcopt.shade.clouds.density", 1f), 0.1f, 10f);
	public static final float DETAIL = clamp(floatProperty("mcopt.shade.clouds.detail", 1f), 0f, 3f);
	static final float CELL_SCALE = 1.6f, BILLOW_SCALE = 1.3f, EDGE = 1.2f, SIGMA_SCALE = 1.3f, ALTO = 1f, ALTO_ABOVE = 600f, ALTO_THICKNESS = 40f,
		ALTO_SIGMA = 0.035f, PHOTON_LIGHT = 0.5f;
	static final float ALTO_CELLS = 4f, ALTO_SOFT = 0.6f, ALTO_ROWS = 0.8f, ALTO_COVER = 0.8f, DT_MAX = 24f, HORIZON_AP = 0.6f;
	static final float FAR_LIGHT_MIP = 4f, FAR_LIGHT_GAIN = 1.5f;
	public static final float ALTITUDE_SCALE = clamp(floatProperty("mcopt.shade.clouds.altitudeScale", 4f), 0f, 50f);
	public static final int MAX_AGE = maxAge(CHECKER);

	public static int maxAge(int n) {
		return clampInt(Integer.getInteger("mcopt.shade.clouds.maxAge", n >= 4 ? 8 : n >= 3 ? 10 : 12), 1, 63);
	}

	public static float density() {
		return Live.f("mcopt.shade.clouds.density", DENSITY, 0.1f, 10f);
	}

	public static float detail() {
		if (System.getProperty("mcopt.shade.clouds.detail") == null && mcopt.metal.shade.Look2.k("clouds") > 0f)
			return mcopt.metal.shade.Look2.v("cloudDetail", 1.5f, 0f, 3f);
		return Live.f("mcopt.shade.clouds.detail", DETAIL, 0f, 3f);
	}

	public static float base() {
		float b = Live.f("mcopt.shade.clouds.base", BASE);
		if (Float.isNaN(b) && !ShadeClouds.blocky() && mcopt.metal.shade.Look2.k("clouds") > 0f) b = mcopt.metal.shade.Look2.v("cloudBase", 380f, 100f, 2000f);
		return b;
	}

	public static float thickness() {
		return Live.f("mcopt.shade.clouds.thickness", THICKNESS, 20f, 600f);
	}

	public static float blockThickness(boolean vanillaCells) {
		return Live.f("mcopt.shade.clouds.blockThickness", vanillaCells ? VANILLA_THICKNESS : BLOCK_THICKNESS, 2f, 64f);
	}

	public static float wind() {
		return Live.f("mcopt.shade.clouds.wind", WIND, 0f, 4f);
	}

	public static boolean cirrus() {
		return Live.b("mcopt.shade.clouds.cirrus", CIRRUS);
	}

	public static float cirrusAbove() {
		return Live.f("mcopt.shade.clouds.cirrusAbove", CIRRUS_ABOVE, 100f, 4000f);
	}

	public static boolean shadows() {
		return Live.b("mcopt.shade.clouds.shadows", SHADOWS);
	}

	public static float shadowStrength() {
		return Live.f("mcopt.shade.clouds.shadowStrength", SHADOW_STRENGTH, 0f, 1f);
	}

	public static boolean dome() {
		return Live.b("mcopt.shade.clouds.dome", DOME);
	}

	public static int steps() {
		return clampInt(Live.i("mcopt.shade.clouds.steps", STEPS), 6, 128);
	}

	public static int lightSteps() {
		return clampInt(Live.i("mcopt.shade.clouds.lightSteps", LIGHT_STEPS), 1, 8);
	}

	public static int domeSteps() {
		return clampInt(Live.i("mcopt.shade.clouds.domeSteps", DOME_STEPS), 4, 64);
	}

	public static float scale() {
		return Live.f("mcopt.shade.clouds.scale", SCALE, 0.2f, 1f);
	}

	public static int checker() {
		return clampInt(Live.i("mcopt.shade.clouds.checker", CHECKER), 1, 4);
	}

	public static float altitudeScale() {
		return Live.f("mcopt.shade.clouds.altitudeScale", ALTITUDE_SCALE, 0f, 50f);
	}

	public static float userCoverage() {
		return Live.f("mcopt.shade.user.cloudCoverage", 0f, -0.5f, 0.5f);
	}

	public static float userType() {
		return Live.f("mcopt.shade.user.cloudType", -1f, -1f, 1f);
	}

	public static float userBrightness() {
		return Live.f("mcopt.shade.user.cloudBrightness", 1f, 0.25f, 2f);
	}

	public static float userOpacity() {
		return Live.f("mcopt.shade.user.cloudOpacity", 1f, 0f, 1f);
	}

	public static float userCirrus() {
		return Live.f("mcopt.shade.user.cirrusAmount", 1f, 0f, 2f);
	}

	public static float cellScale() {
		return Math.max(0.5f, Math.min(3f, Live.f("mcopt.shade.clouds.cellScale", CELL_SCALE, 0.5f, 3f) / Live.f("mcopt.shade.clouds.size", 1f, 0.4f, 2f)));
	}

	public static float billowScale() {
		return Live.f("mcopt.shade.clouds.billowScale", BILLOW_SCALE, 0.5f, 3f);
	}

	public static float edge() {
		return Live.f("mcopt.shade.clouds.edge", EDGE, 0.5f, 3f);
	}

	public static float photonLight() {
		return Live.f("mcopt.shade.clouds.photonLight", PHOTON_LIGHT, 0f, 1f);
	}

	public static float sigmaScale() {
		return Live.f("mcopt.shade.clouds.sigmaScale", SIGMA_SCALE, 0.25f, 4f);
	}

	public static float alto() {
		return Live.f("mcopt.shade.clouds.alto", ALTO, 0f, 2f);
	}

	public static float altoDay() {
		return Live.f("mcopt.shade.clouds.altoDay", -1f, -1f, 1f);
	}

	public static float altoAbove() {
		return Live.f("mcopt.shade.clouds.altoAbove", ALTO_ABOVE, 50f, 1500f);
	}

	public static float altoThickness() {
		return Live.f("mcopt.shade.clouds.altoThickness", ALTO_THICKNESS, 10f, 200f);
	}

	public static float altoCells() {
		return Live.f("mcopt.shade.clouds.altoCells", ALTO_CELLS, 1f, 16f);
	}

	public static float altoSoft() {
		return Live.f("mcopt.shade.clouds.altoSoft", ALTO_SOFT, 0.2f, 2f);
	}

	public static float altoRows() {
		return Live.f("mcopt.shade.clouds.altoRows", ALTO_ROWS, 0f, 1f);
	}

	public static float altoCover() {
		return Live.f("mcopt.shade.clouds.altoCover", ALTO_COVER, 0f, 1f);
	}

	public static float dtMax() {
		return Live.f("mcopt.shade.clouds.dtMax", DT_MAX, 8f, 96f);
	}

	public static float horizonAp() {
		return Live.f("mcopt.shade.clouds.horizonAp", HORIZON_AP, 0f, 1f);
	}

	public static float farLightMip() {
		return Live.f("mcopt.shade.clouds.farLightMip", FAR_LIGHT_MIP, 0f, 6f);
	}

	public static float farLightGain() {
		return Live.f("mcopt.shade.clouds.farLightGain", FAR_LIGHT_GAIN, 0.5f, 3f);
	}

	public static float altoSigma() {
		return Live.f("mcopt.shade.clouds.altoSigma", ALTO_SIGMA, 0.01f, 1f);
	}
	public static final int DEBUG = Integer.getInteger("mcopt.shade.clouds.debug", 0);
	public static final boolean LEAN = flag("mcopt.shade.clouds.lean", true);
	public static final int DEV_NO_SCREEN = 1, DEV_NO_MAPS = 2, DEV_NO_SKY = 4, DEV_NO_FOG = 8, DEV_NO_SHADOW_USE = 16, DEV_NO_VL = 32,
		DEV_OLD_FOG = 256, DEV_OLD_VL = 512, DEV_OLD_RESOLVE = 1024, DEV_OLD_MARCH = 2048, DEV_SCALE_ALT = 4096, DEV_OLD_MIP = 8192,
		DEV_OLD_DOME = 16384, DEV_OLD_STABLE = 32768, DEV_OLD_LIGHT = 65536, DEV_OLD_BATCH = 131072, DEV_OLD_PAIR = 262144,
		DEV_CHECKER_ALT = 524288, DEV_OLD_SHADOW = 1048576,
		DEV_EARLY_FOG = 2097152,
		DEV_NO_AP = 4194304,
		DEV_AP_SUN = 8388608;
	public static boolean aerialSun() {
		return "true".equalsIgnoreCase(System.getProperty("mcopt.shade.aerialSun", "false").trim());
	}
	public static boolean lateFog() {
		return flag("mcopt.shade.clouds.lateFog", true);
	}
	public static final int DEV_OLD_M33 = DEV_OLD_STABLE | DEV_OLD_LIGHT | DEV_OLD_BATCH | DEV_OLD_PAIR;
	public static final int DEV_OLD_ALL = DEV_OLD_FOG | DEV_OLD_VL | DEV_OLD_RESOLVE | DEV_OLD_MARCH | DEV_OLD_MIP | DEV_OLD_DOME;
	public static final float SCALE_ALT = clamp(floatProperty("mcopt.shade.clouds.scaleAlt", 0.4f), 0.2f, 1f);

	public static int devBits() {
		return Integer.getInteger("mcopt.shade.clouds.dev", 0) | (LEAN ? 0 : DEV_OLD_ALL);
	}
	public static final int MODE_STABLE = 1;
	public static final int MODE_LIGHT2 = 2;
	public static final int MODE_BATCH = 4;
	public static final int MODE_PAIR = 8;
	public static final int MODE_EDGE = 16;
	public static final int MODE_DRIFT = 32;
	public static final int MODE_ZOOM = 64;

	public static int modeBits() {
		if (!M33) return 0;
		int dev = Integer.getInteger("mcopt.shade.clouds.dev", 0);
		return (flag("mcopt.shade.clouds.stable", true) && (dev & DEV_OLD_STABLE) == 0 ? MODE_STABLE : 0)
			| (flag("mcopt.shade.clouds.halfLight", false) && (dev & DEV_OLD_LIGHT) == 0 ? MODE_LIGHT2 : 0)
			| (flag("mcopt.shade.clouds.batch", true) && (dev & DEV_OLD_BATCH) == 0 ? MODE_BATCH : 0)
			| (flag("mcopt.shade.clouds.pair", true) && (dev & DEV_OLD_PAIR) == 0 ? MODE_PAIR : 0)
			| (flag("mcopt.shade.clouds.edgeGate", true) ? MODE_EDGE : 0)
			| (flag("mcopt.shade.clouds.driftClamp", true) ? MODE_DRIFT : 0)
			| (flag("mcopt.shade.clouds.zoomAge", true) ? MODE_ZOOM : 0);
	}
	public static boolean smooth() {
		return flag("mcopt.shade.clouds.smooth", SMOOTH_DEFAULT);
	}

	static final boolean SMOOTH_DEFAULT = false;
	public static final boolean GPU_TIMER = Boolean.getBoolean("mcopt.shade.clouds.gpuTimer");
	public static final boolean LEAN_PASSES = !"false".equals(System.getProperty("mcopt.shade.cloudLean"));
	public static final boolean LOG = GPU_TIMER || Boolean.getBoolean("mcopt.shade.clouds.log");

	private CloudConfig() {
	}

	public static String source() {
		return mcopt.metal.shade.ShadeMsl.prelude() + "\n" + mcopt.metal.shade.ShadeMsl.resource("clouds.metal");
	}

	static String describe() {
		return (BLOCKY ? "blocky at start, " : "") + "preset " + Shade.PRESET + ", scale " + SCALE + " (" + CHECKER + "x" + CHECKER + " checkerboard)" + ", " + STEPS + "/" + LIGHT_STEPS + " steps"
			+ (SHADOWS ? ", shadows " + SHADOW_STRENGTH : ", no shadows") + (DOME ? ", dome " + DOME_STEPS + " steps" : "") + (CIRRUS ? ", cirrus" : "")
			+ (LEAN ? "" : ", not lean (M3 passes)");
	}

	/** Russet: the preset's defaults again (Shade.reread); each is read every frame. */
	public static void reread() {
		TIER = Shade.TIER;
		SCALE = clamp(floatProperty("mcopt.shade.clouds.scale", new float[] {0.4f, 0.45f, 0.5f, 0.67f}[TIER]), 0.2f, 1f);
		CHECKER = clampInt(Integer.getInteger("mcopt.shade.clouds.checker", new int[] {3, 3, 2, 2}[TIER]), 1, 4);
		STEPS = clampInt(Integer.getInteger("mcopt.shade.clouds.steps", new int[] {20, 20, 40, 56}[TIER]), 6, 128);
		LIGHT_STEPS = clampInt(Integer.getInteger("mcopt.shade.clouds.lightSteps", new int[] {3, 3, 4, 5}[TIER]), 1, 8);
		DOME_STEPS = clampInt(Integer.getInteger("mcopt.shade.clouds.domeSteps", new int[] {8, 10, 12, 16}[TIER]), 4, 64);
		DOME_EVERY = Integer.getInteger("mcopt.shade.clouds.domeEvery", TIER <= 1 ? 8 : 4) >= 8 ? 8 : 4;
	}

	static boolean flag(String key, boolean def) {
		String v = System.getProperty(key);
		return v == null ? def : Boolean.parseBoolean(v.trim());
	}

	static float floatProperty(String key, float def) {
		String v = System.getProperty(key);
		if (v == null) return def;
		try {
			return Float.parseFloat(v.trim());
		} catch (NumberFormatException e) {
			return def;
		}
	}

	private static float clamp(float v, float lo, float hi) {
		return Math.max(lo, Math.min(hi, v));
	}

	private static int clampInt(int v, int lo, int hi) {
		return Math.max(lo, Math.min(hi, v));
	}

	public static void warmUp(long ctx) {
		long lib = mcopt.metal.shade.ShadeCompile.library(ctx, source());
		try {
			int failed = CloudNative.warm(ctx, lib);
			if (failed != 0) throw new IllegalStateException(failed + " cloud pipelines failed");
			if (LEAN_PASSES) CloudNative.warmLean(ctx, lib, devBits(), modeBits(), ShadeClouds.leanStyle());
		} finally {
			mcopt.metal.MetalBridge.release(lib);
		}
	}
}
