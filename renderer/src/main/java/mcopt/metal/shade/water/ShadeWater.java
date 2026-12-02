// Modified for Russet: follows Shade.INSTALLED (the shaders loaded, as they can be switched while the game runs) where it read Shade.ENABLED;
// the preset's reflections and wave bake, the style and glossy glass read again (reread), the module's own passes made again with them.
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
package mcopt.metal.shade.water;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import mcopt.metal.shade.Shade;
import mcopt.metal.shade.ShadeMsl;
import org.lwjgl.system.MemoryUtil;

public final class ShadeWater {
	public static boolean fast() {
		if (!ON) return false;
		String q = mcopt.metal.shade.Live.s("mcopt.shade.water.quality", "normal");
		if ("fast".equalsIgnoreCase(q)) return true;
		if (!"auto".equalsIgnoreCase(q)) return false;
		int cores = mcopt.metal.Profile.gpuCores();
		return cores > 0 && cores <= 8;
	}

	public static boolean medium() {
		return ON && "medium".equalsIgnoreCase(mcopt.metal.shade.Live.s("mcopt.shade.water.quality", "normal"));
	}

	static boolean fastNoCopy() {
		return fast() && Boolean.getBoolean("mcopt.shade.water.fastNoCopy");
	}
	public static final boolean MODULE = Boolean.parseBoolean(System.getProperty("mcopt.shade.water", "true"));
	public static final boolean ON = Shade.INSTALLED && MODULE;
	public static final boolean SSR = Boolean.parseBoolean(System.getProperty("mcopt.shade.ssr", "true"));
	public static volatile boolean SSR_QUAD = Boolean.parseBoolean(System.getProperty("mcopt.shade.ssrQuad", Shade.TIER >= 3 ? "false" : "true"));
	public static volatile int SSR_STEPS = Math.clamp(Integer.getInteger("mcopt.shade.ssrSteps", new int[] {16, 24, 24, 32}[Shade.TIER]), 4, 64);
	public static final boolean SSR_EXACT = Boolean.parseBoolean(System.getProperty("mcopt.shade.water.ssrExact", "true"));
	private static final float SSR_EXACT_THICK = Math.clamp(floatProperty("mcopt.shade.water.ssrExactThick", 2f), 0.1f, 64f);
	private static final int SSR_EXACT_BUDGET = Math.clamp(Integer.getInteger("mcopt.shade.water.ssrExactBudget", 32), 1, 160);
	private static final boolean SSR_THIN = Boolean.parseBoolean(System.getProperty("mcopt.shade.water.ssrThin", "true"));
	public static final boolean PANO = Boolean.parseBoolean(System.getProperty("mcopt.shade.water.pano", "true"));
	public static final float SSR_DIST = Math.clamp(floatProperty("mcopt.shade.ssrDist", 512f), 8f, 1024f);
	public static final float WAVES = Math.clamp(floatProperty("mcopt.shade.waterWaves", 1f), 0f, 4f);
	public static final boolean CAUSTICS = Boolean.parseBoolean(System.getProperty("mcopt.shade.caustics", "true"));
	static final float CAUSTIC_GAIN = 2.5f;
	public static final boolean FOAM = Boolean.parseBoolean(System.getProperty("mcopt.shade.waterFoam", "true"));
	public static final float REFLECT = Math.clamp(floatProperty("mcopt.shade.waterReflect", 1f), 0f, 2f);
	public static volatile boolean GLOSSY = Boolean.parseBoolean(System.getProperty("mcopt.shade.glossy", "false"));
	public static final boolean BAKE = Boolean.parseBoolean(System.getProperty("mcopt.shade.waterBake", "true"));
	public static volatile int BAKE_SIZE = Integer.getInteger("mcopt.shade.waterBakeSize", Shade.TIER >= 2 ? 1024 : 512) >= 1024 ? 1024 : 512;
	public static final boolean SSR_PREV = Boolean.parseBoolean(System.getProperty("mcopt.shade.ssrPrev", "true"));
	public static final boolean DETAIL = Boolean.parseBoolean(System.getProperty("mcopt.shade.waterDetail", "true"));
	public static final int DETAIL_SIZE = Integer.getInteger("mcopt.shade.waterDetailSize", 256) >= 512 ? 512 : 256;
	private static volatile boolean DETAIL_EXTRAS = Boolean.parseBoolean(System.getProperty("mcopt.shade.waterDetailExtras",
		String.valueOf(!"m21".equals(System.getProperty("mcopt.shade.water.style", "photon")))));
	private static final String PATTERN_FAR = System.getProperty("mcopt.shade.waterPatternFar", "0.075");
	private static volatile int DETAIL_FAR = Math.clamp(Integer.getInteger("mcopt.shade.waterDetailFar",
		"m21".equals(System.getProperty("mcopt.shade.water.style", "photon")) ? 96 : 112), 32, 512);
	public static final boolean SSR_EDGE = Boolean.parseBoolean(System.getProperty("mcopt.shade.ssrEdge", "true"));
	public static final boolean EDGE_REFL = Boolean.parseBoolean(System.getProperty("mcopt.shade.water.edgeRefl", "true"));
	public static final float SSR_THICK = Math.clamp(floatProperty("mcopt.shade.water.ssrThick", SSR_EXACT ? 1.5f : 3f), 0.5f, 8f);
	public static final boolean SSR_BEHIND = Boolean.parseBoolean(System.getProperty("mcopt.shade.water.ssrBehind", String.valueOf(!SSR_EXACT)));
	public static final float SSR_TOP = Math.clamp(floatProperty("mcopt.shade.water.ssrTop", 0.15f), 0.001f, 1f);
	public static final float SSR_SIDE = Math.clamp(floatProperty("mcopt.shade.water.ssrSide", 0.25f), 0.001f, 1f);
	public static final float SSR_SIDE_END = Math.clamp(floatProperty("mcopt.shade.water.ssrSideEnd", 0f), 0f, 1f);
	public static final boolean RTR = Boolean.parseBoolean(System.getProperty("mcopt.shade.water.rtr", "true"));
	public static final boolean RHIST = Boolean.parseBoolean(System.getProperty("mcopt.shade.water.reflHist", "false"))
		&& mcopt.metal.shade.ShadeConfig.HDR && mcopt.metal.shade.taa.TaaConfig.ENABLED;
	public static final boolean MIRROR_AA = Boolean.parseBoolean(System.getProperty("mcopt.shade.water.mirrorAA", "false"));
	public static volatile boolean SMOOTH = !"m21".equals(System.getProperty("mcopt.shade.water.style", "photon"));
	static final float CALM = Math.clamp(floatProperty("mcopt.shade.water.calm", 0.55f), 0.05f, 2f);
	static final float RIPPLE = Math.clamp(floatProperty("mcopt.shade.water.ripple", 2.0f), 0f, 3f);
	public static final boolean GLINT_GRAZE = Boolean.parseBoolean(System.getProperty("mcopt.shade.waterGlintGraze", "true"));
	public static float shadowSoft() {
		if (!ON || fast()) return 0f;
		String v = System.getProperty("mcopt.shade.waterShadowSoft");
		if (v == null) return SHADOW_SOFT_DEFAULT;
		try {
			return Math.clamp(Float.parseFloat(v.trim()), 0f, 8f);
		} catch (NumberFormatException e) {
			return SHADOW_SOFT_DEFAULT;
		}
	}

	public static float shadowContact() {
		return Math.max(mcopt.metal.shade.vl.VlConfig.live("mcopt.shade.waterShadowContact", 0f), 0f);
	}

	public static final boolean SWELL_CODE = Boolean.parseBoolean(System.getProperty("mcopt.shade.water.swellCode", "true"));
	public static final boolean GLITTER_CODE = Boolean.parseBoolean(System.getProperty("mcopt.shade.water.glitterCode", String.valueOf(SWELL_CODE)));
	static final boolean SWELL_DEV = mcopt.metal.shade.ShadeLean.DEV_DEFINES.contains("SHADE_WATER_SWELL ");

	public static boolean swellCompiled() {
		return ON && (SWELL_CODE || SWELL_DEV);
	}

	static final int RES_OPEN = 9;
	private static final long[] OPEN_TEX = new long[3];
	private static int openNext;
	private static boolean openFailed;
	private static float openFar = -1f;

	static void openMap(ByteBuffer rgba, int size, float far) {
		if (openFailed || !mcopt.metal.shade.ShadeConfig.HDR || !mcopt.metal.shade.ShadeRender.ready()) return;
		try {
			int i = openNext;
			if (OPEN_TEX[i] == 0) OPEN_TEX[i] = mcopt.metal.shade.ShadeRender.textureCpu(size, size, "mcopt shade water: open-water map " + i);
			mcopt.metal.shade.ShadeRender.upload(OPEN_TEX[i], 0, 0, size, size, MemoryUtil.memAddress(rgba), size * 4);
			openPending = OPEN_TEX[i];
			openPendingFar = far;
			openNext = (i + 1) % OPEN_TEX.length;
		} catch (Throwable e) {
			openFailed = true;
			openFar = -1f;
			System.out.println("[mcopt] shade: water open-water map failed, the swell is the same everywhere from now on: " + e);
		}
	}

	static void openNone() {
		openFar = -1f;
		openPending = 0;
	}

	private static long openPending;
	private static float openPendingFar = -1f;

	public static void publishOpen() {
		if (openPending == 0) return;
		mcopt.metal.shade.ShadeRender.resource(RES_OPEN, openPending);
		openFar = openPendingFar;
		openPending = 0;
	}

	static final float SHADOW_SOFT_DEFAULT = 2f;
	static final boolean FAR_CODE = Boolean.getBoolean("mcopt.shade.water.farCode") || floatProperty("mcopt.shade.water.far", 0f) > 0f;
	public static boolean farCode() {
		return FAR_CODE;
	}

	static final String FAR_CUT = System.getProperty("mcopt.shade.water.farCut", "ssr,sky,shadow,rtr,detail,caus");

	public static final boolean CLOCK = Boolean.parseBoolean(System.getProperty("mcopt.shade.waterClock", "true"));
	public static final String TRANSLUCENT = "minecraft:pipeline/translucent_terrain", TRANSLUCENT_MULTIDRAW = "minecraft:pipeline/translucent_terrain_multidraw";

	public static boolean translucentTerrain(String pipelineName) {
		return TRANSLUCENT.equals(pipelineName) || TRANSLUCENT_MULTIDRAW.equals(pipelineName);
	}

	private static long state;
	private static boolean failed;
	private static final ByteBuffer PARAMS = ByteBuffer.allocateDirect(160).order(ByteOrder.nativeOrder());
	private static int captures;

	private ShadeWater() {
	}

	private static float floatProperty(String key, float def) {
		try {
			return Float.parseFloat(System.getProperty(key, Float.toString(def)));
		} catch (NumberFormatException e) {
			return def;
		}
	}

	public static String prelude() {
		StringBuilder b = new StringBuilder("#define SHADE_WATER 1\n");
		if (SSR) b.append("#define SHADE_SSR 1\n");
		if (SSR_QUAD) b.append("#define SHADE_SSR_QUAD 1\n");
		if (SSR_EXACT) b.append("#define SHADE_SSR_HIER 1\n#define SHADE_SSRH_THICK ").append(SSR_EXACT_THICK).append("\n#define SHADE_SSRH_BUDGET ").append(SSR_EXACT_BUDGET).append('\n');
		if (SSR_EXACT && SSR_THIN) b.append("#define SHADE_SSRH_THIN 1\n");
		if (SSR_EXACT && Boolean.parseBoolean(System.getProperty("mcopt.shade.water.ssrOwn", "true"))) b.append("#define SHADE_SSRH_OWN 1\n");
		if (SSR_EXACT && Boolean.getBoolean("mcopt.shade.water.ssrExactDebug")) b.append("#define SHADE_SSRH_DEBUG 1\n");
		b.append("#define SHADE_SSR_STEPS ").append(SSR_STEPS).append('\n');
		if (CAUSTICS) b.append("#define SHADE_CAUSTICS 1\n");
		if (FOAM) b.append("#define SHADE_FOAM 1\n");
		if (GLOSSY) b.append("#define SHADE_GLOSSY 1\n");
		if (SSR_PREV) b.append("#define SHADE_SSR_PREV 1\n");
		if (DETAIL) {
			b.append("#define SHADE_WATER_DETAIL 1\n#define SHADE_WATER_DETAIL_SIZE ").append(DETAIL_SIZE).append("\n#define SHADE_WATER_DETAIL_FAR ")
				.append(DETAIL_FAR).append(".0\n#define SHADE_WATER_PATTERN_FAR ").append(Float.parseFloat(PATTERN_FAR)).append('\n');
			if (DETAIL_EXTRAS) b.append("#define SHADE_WATER_DETAIL_EXTRAS 1\n");
		}
		if (SSR_EDGE) b.append("#define SHADE_SSR_EDGE 1\n");
		b.append("#define SHADE_SSR_THICK_K ").append(SSR_THICK).append("\n#define SHADE_SSR_BEHIND ").append(SSR_BEHIND ? 1 : 0)
			.append("\n#define SHADE_SSR_TOP ").append(SSR_TOP).append("\n#define SHADE_SSR_SIDE ").append(SSR_SIDE)
			.append("\n#define SHADE_SSR_SIDE_END ").append(SSR_SIDE_END).append('\n');
		if (Boolean.parseBoolean(System.getProperty("mcopt.shade.water.rawz", "true"))) b.append("#define SHADE_SSR_RAWZ 1\n");
		if (Boolean.parseBoolean(System.getProperty("mcopt.shade.water.ssrLean", "true"))) b.append("#define SHADE_SSR_LEAN2 1\n");
		if (Boolean.getBoolean("mcopt.shade.wdev")) b.append("#define SHADE_WDEV_ON 1\n");
		if (EDGE_REFL) b.append("#define SHADE_WATER_EDGE_REFL 1\n");
		if (SMOOTH && SSR_QUAD && Boolean.parseBoolean(System.getProperty("mcopt.shade.water.ssrLane", "true"))) b.append("#define SHADE_SSR_LANE 1\n");
		if (SMOOTH) b.append("#define SHADE_WATER_SMOOTH 1\n");
		if (GLINT_GRAZE) b.append("#define SHADE_WATER_GLINT_GRAZE 1\n");
		if (SWELL_CODE) {
			b.append("#define SHADE_WATER_SWELL 1\n");
			if (mcopt.metal.shade.ShadeConfig.HDR && Boolean.parseBoolean(System.getProperty("mcopt.shade.water.swellBake", "true")))
				b.append("#define SHADE_WATER_SWELL_BAKED 1\n");
		}
		if (GLITTER_CODE) b.append("#define SHADE_WATER_GLITTER 1\n");
		if (BAKE) b.append("#define SHADE_WAVE_BAKE 1\n#define SHADE_WAVE_BAKE_SIZE ").append(BAKE_SIZE).append('\n');
		b.append("#define SHADE_WATER_SUBRECT 1\n");
		if (mcopt.metal.shade.taa.TaaConfig.ENABLED) b.append("#define SHADE_WATER_TAA 1\n");
		if (RTR && mcopt.metal.shade.taa.TaaConfig.ENABLED) b.append("#define SHADE_WATER_RTR 1\n");
		if (PANO && mcopt.metal.shade.taa.TaaConfig.ENABLED) b.append("#define SHADE_WATER_PANO 1\n");
		if (RHIST) b.append("#define SHADE_WATER_RHIST 1\n");
		if (MIRROR_AA) b.append("#define SHADE_WATER_MIRROR_AA 1\n");
		if (!Boolean.parseBoolean(System.getProperty("mcopt.shade.water.ssrJitterFrame", "true"))) b.append("#define SHADE_SSR_JITTER_STILL 1\n");
		if (!"false".equals(System.getProperty("mcopt.shade.water.coldOther"))) b.append("#define SHADE_OWN_COLD_OTHER 1\n");
		if (FAR_CODE) {
			b.append("#define SHADE_WFAR_ANY 1\n");
			for (String c : FAR_CUT.split(",")) {
				String t = c.trim().toUpperCase(java.util.Locale.ROOT);
				if (t.matches("SSR|SKY|SHADOW|RTR|DETAIL|CAUS")) b.append("#define SHADE_WFAR_").append(t).append(" 1\n");
			}
		}
		return b.append(ShadeMsl.resource("water.metal")).append('\n').toString();
	}

	public static void reread() {
		SSR_QUAD = Boolean.parseBoolean(System.getProperty("mcopt.shade.ssrQuad", Shade.TIER >= 3 ? "false" : "true"));
		SSR_STEPS = Math.clamp(Integer.getInteger("mcopt.shade.ssrSteps", new int[] {16, 24, 24, 32}[Shade.TIER]), 4, 64);
		GLOSSY = Boolean.parseBoolean(System.getProperty("mcopt.shade.glossy", "false"));
		BAKE_SIZE = Integer.getInteger("mcopt.shade.waterBakeSize", Shade.TIER >= 2 ? 1024 : 512) >= 1024 ? 1024 : 512;
		DETAIL_EXTRAS = Boolean.parseBoolean(System.getProperty("mcopt.shade.waterDetailExtras",
		String.valueOf(!"m21".equals(System.getProperty("mcopt.shade.water.style", "photon")))));
		DETAIL_FAR = Math.clamp(Integer.getInteger("mcopt.shade.waterDetailFar",
		"m21".equals(System.getProperty("mcopt.shade.water.style", "photon")) ? 96 : 112), 32, 512);
		SMOOTH = !"m21".equals(System.getProperty("mcopt.shade.water.style", "photon"));
		long[] old = {library, bakePso, bakeDetailPso};
		library = bakePso = bakeDetailPso = 0;
		bakeFailed = bakedOnce = false;
		hzStale = state != 0;
		mcopt.metal.shade.ShadeLive.later(() -> {
			for (long h : old) if (h != 0) mcopt.metal.MetalBridge.release(h);
		});
	}

	/** Russet: the coarse depth's pipeline is from an old library (reread). */
	private static boolean hzStale;

	private static void hz() {
		if (!SSR) return;
		try {
			long t0 = mcopt.metal.shade.ShadeCompile.now();
			if (SSR_EXACT) WaterNative.setPyr(state, mcopt.metal.shade.ShadeRender.pipeline(library(), "shade_fs_vs", "shade_water_pyr_fs", mcopt.metal.shade.ShadeRender.RG16F,
				mcopt.metal.shade.ShadeRender.BLEND_NONE), mcopt.metal.shade.ShadeRender.pipeline(library(), "shade_fs_vs", "shade_water_pyr2_fs", mcopt.metal.shade.ShadeRender.RG16F,
				mcopt.metal.shade.ShadeRender.BLEND_NONE));
			if (!SSR_EXACT || Boolean.getBoolean("mcopt.shade.water.ssrBoth")) WaterNative.setHz(state, mcopt.metal.shade.ShadeRender.pipeline(library(), "shade_fs_vs", "shade_water_hz_fs", mcopt.metal.shade.ShadeRender.R32F,
				mcopt.metal.shade.ShadeRender.BLEND_NONE));
			mcopt.metal.shade.ShadeCompile.setup("water", t0);
		} catch (Throwable e) {
			System.out.println("[mcopt] shade: water coarse depth failed, SSR finds nothing: " + e);
		}
	}

	private static boolean ready(long ctx) {
		if (state != 0) {
			if (hzStale) {
				hzStale = false;
				hz();
			}
			return true;
		}
		if (failed || ctx == 0) return false;
		try {
			state = WaterNative.create(ctx);
			hz();
			System.out.println("[mcopt] shade: water on (ssr " + SSR + (SSR_EXACT ? " exact" : "") + (SSR_QUAD ? " quad" : "") + ", " + SSR_STEPS + " steps, " + SSR_DIST + " blocks; waves " + WAVES
				+ ", detail " + DETAIL + ", ssr edges " + SSR_EDGE + ", real-time clock " + CLOCK + ", caustics " + CAUSTICS + ", foam " + FOAM + ", glossy " + GLOSSY + ", prev-frame reflections " + SSR_PREV + ", baked waves " + BAKE + ", glint graze " + GLINT_GRAZE + ", edge reflections " + EDGE_REFL + ", reflection history " + RHIST + ", mirror AA " + MIRROR_AA + ", style " + (SMOOTH ? "photon (calm " + CALM + ", ripple " + RIPPLE + ")" : "m21") + ")");
		} catch (Throwable e) {
			failed = true;
			System.out.println("[mcopt] shade: water setup failed, M1 water from now on: " + e);
		}
		return state != 0;
	}

	private static long bakePso, bakeDetailPso, bakeSwellPso, swellTex, library;
	private static boolean bakeFailed, bakedOnce;
	private static int capturesAtBake = -1, swellFrame;
	static final int RES_SWELL = 15;

	static int captures() {
		return captures;
	}

	static long passLibrary() {
		return library();
	}

	private static long library() {
		if (library == 0) library = mcopt.metal.shade.ShadeRender.library(librarySource());
		return library;
	}

	public static String librarySource() {
		return mcopt.metal.shade.ShadeRender.prelude() + mcopt.metal.shade.ShadeRender.postSource() + prelude();
	}

	public static void bake(long ctx, long enc) {
		if (!BAKE || bakeFailed || enc == 0 || !ready(ctx)) return;
		boolean recent = captures != capturesAtBake;
		capturesAtBake = captures;
		boolean wavesOff = mcopt.metal.shade.ShadeSettings.waves() <= 0f;
		if (bakedOnce && (!recent || wavesOff || Boolean.getBoolean("mcopt.shade.water.devNoBake"))) {
			if (swellTex != 0 && mcopt.metal.shade.ShadeConfig.HDR && mcopt.metal.shade.ShadeRender.ready())
				mcopt.metal.shade.ShadeRender.resource(RES_SWELL, swellTex);
			WaterNative.wavesKeep(state);
			return;
		}
		bakedOnce = true;
		try {
			if (bakePso == 0) {
				long t0 = mcopt.metal.shade.ShadeCompile.now();
				bakePso = mcopt.metal.shade.ShadeRender.pipeline(library(), "shade_fs_vs", "shade_water_bake_fs", mcopt.metal.shade.ShadeRender.RGBA16F,
					mcopt.metal.shade.ShadeRender.BLEND_NONE);
				mcopt.metal.shade.ShadeCompile.setup("water", t0);
			}
			long tex = WaterNative.waves(ctx, state, BAKE_SIZE);
			mcopt.metal.shade.ShadeRender.pass(enc, bakePso, tex, mcopt.metal.shade.ShadeRender.DONT_CARE, null, null, "mcopt shade water: wave bake");
			if (DETAIL) {
				if (bakeDetailPso == 0) {
					long t0 = mcopt.metal.shade.ShadeCompile.now();
					bakeDetailPso = mcopt.metal.shade.ShadeRender.pipeline(library(), "shade_fs_vs", "shade_water_bake_detail_fs",
						mcopt.metal.shade.ShadeRender.RGBA16F, mcopt.metal.shade.ShadeRender.BLEND_NONE);
					mcopt.metal.shade.ShadeCompile.setup("water", t0);
				}
				long det = WaterNative.wavesDetail(ctx, state, DETAIL_SIZE);
				mcopt.metal.shade.ShadeRender.pass(enc, bakeDetailPso, det, mcopt.metal.shade.ShadeRender.DONT_CARE, null, null, "mcopt shade water: ripple bake");
			}
			boolean wantSwell = SWELL_CODE && mcopt.metal.shade.ShadeConfig.HDR && mcopt.metal.shade.ShadeRender.ready()
				&& !fast() && mcopt.metal.shade.Live.b("mcopt.shade.water.swellBake", true)
				&& mcopt.metal.shade.Live.f("mcopt.shade.water.swell", 1.3f, 0f, 3f) > 0f;
			if (wantSwell) {
				if (swellTex == 0 || (swellFrame++ & 1) == 0) {
					if (bakeSwellPso == 0) {
						long t0 = mcopt.metal.shade.ShadeCompile.now();
						bakeSwellPso = mcopt.metal.shade.ShadeRender.pipeline(library(), "shade_fs_vs", "shade_water_bake_swell_fs",
							mcopt.metal.shade.ShadeRender.RGBA16F, mcopt.metal.shade.ShadeRender.BLEND_NONE);
						mcopt.metal.shade.ShadeCompile.setup("water", t0);
					}
					swellTex = WaterNative.wavesSwell(ctx, state, 256);
					mcopt.metal.shade.ShadeRender.pass(enc, bakeSwellPso, swellTex, mcopt.metal.shade.ShadeRender.DONT_CARE, null, null, "mcopt shade water: swell bake");
				}
				mcopt.metal.shade.ShadeRender.resource(RES_SWELL, swellTex);
			} else if (swellTex != 0 && mcopt.metal.shade.ShadeConfig.HDR && mcopt.metal.shade.ShadeRender.ready()) {
				mcopt.metal.shade.ShadeRender.resource(RES_SWELL, swellTex);
			}
			WaterNative.wavesDone(enc, state);
		} catch (Throwable e) {
			bakeFailed = true;
			System.out.println("[mcopt] shade: water wave bake failed, per-pixel waves from now on: " + e);
		}
	}

	public static void bind(long ctx, long enc) {
		if (ready(ctx)) WaterNative.bind(enc);
	}

	public static boolean capture(long ctx, long enc) {
		if (!ready(ctx) || fastNoCopy()) return false;
		boolean done = WaterNative.capture(enc, state) != 0;
		if (done && captures++ == 0) System.out.println("[mcopt] shade: water scene copy active");
		return done;
	}

	public static volatile float dhSwell;

	public static int offBits() {
		String u = "mcopt.shade.user.";
		int b = 0;
		boolean refl = mcopt.metal.shade.ShadeSettings.reflect() > 0f;
		if (!refl) b |= ShadeMsl.WOFF_REFL;
		if (!mcopt.metal.shade.ShadeSettings.ssr()) b |= ShadeMsl.WOFF_SSR;
		if (mcopt.metal.shade.Live.f("mcopt.shade.water.swell", 1.3f, 0f, 3f) <= 0f) b |= ShadeMsl.WOFF_SWELL;
		if (!CAUSTICS || mcopt.metal.shade.Live.f(u + "caustics", 1f, 0f, 2f) <= 0f) b |= ShadeMsl.WOFF_CAUSTICS;
		if (mcopt.metal.shade.Live.f(u + "foam", 1f, 0f, 3f) <= 0f) b |= ShadeMsl.WOFF_FOAM;
		if (!ShadeWaterPano.on() || mcopt.metal.shade.Live.f("mcopt.shade.water.reflPano", 1f, 0f, 1f) <= 0f) b |= ShadeMsl.WOFF_PANO;
		if (shadowSoft() <= 0f) b |= ShadeMsl.WOFF_WSHADOW;
		if (!RTR || mcopt.metal.shade.Live.f("mcopt.shade.water.reflTemporal", 0.8f, 0f, 0.95f) <= 0f) b |= ShadeMsl.WOFF_RTR;
		if (mcopt.metal.shade.Live.f(u + "glint", 1f, 0f, 3f) <= 0f) b |= ShadeMsl.WOFF_GLINT;
		if (medium()) b |= ShadeMsl.WOFF_SSR | ShadeMsl.WOFF_PANO;
		if (fast()) b |= ShadeMsl.WOFF_FAST | ShadeMsl.WOFF_SSR | ShadeMsl.WOFF_PANO | ShadeMsl.WOFF_RTR | ShadeMsl.WOFF_SWELL | ShadeMsl.WOFF_FOAM
			| ShadeMsl.WOFF_WSHADOW;
		return b;
	}

	public static void frame(long ctx, float[] still, float[] flow, float surfaceY, float wetness) {
		if (!ready(ctx)) return;
		dhSwell = swellCompiled() && mcopt.metal.shade.Live.f("mcopt.shade.dh.waterSwell", 1f, 0f, 1f) > 0.5f
			? mcopt.metal.shade.Live.f("mcopt.shade.water.swell", 1.3f, 0f, 3f) * (openFar < 0f ? 1f : openFar) * (1f + 0.8f * wetness) : 0f;
		ByteBuffer p = PARAMS;
		for (int i = 0; i < 4; i++) p.putFloat(i * 4, still[i]);
		for (int i = 0; i < 4; i++) p.putFloat(16 + i * 4, flow[i]);
		p.putFloat(32, Boolean.getBoolean("mcopt.shade.water.devNoPyr") ? 1f : 0f).putFloat(36, surfaceY).putFloat(40, wetness).putFloat(44, 0f);
		float ssrDist = Math.clamp(mcopt.metal.shade.Live.f("mcopt.shade.ssrDist", SSR_DIST), 8f, 1024f);
		boolean fast = fast(), noSsr = fast || medium();
		p.putFloat(48, mcopt.metal.shade.ShadeSettings.waves()).putFloat(52, mcopt.metal.shade.ShadeSettings.ssr() && !noSsr ? ssrDist : 0f)
			.putFloat(56, mcopt.metal.shade.ShadeSettings.reflect())
			.putFloat(60, CAUSTICS ? mcopt.metal.shade.Live.f("mcopt.shade.user.caustics", 1f, 0f, 2f) : 0f);
		p.putFloat(64, fast ? 0f : mcopt.metal.shade.Live.f("mcopt.shade.water.swell", 1.3f, 0f, 3f)).putFloat(68, mcopt.metal.shade.Live.f("mcopt.shade.water.swellMask", 0.45f, 0f, 1f))
			.putFloat(72, mcopt.metal.shade.Live.f("mcopt.shade.water.swellGlow", 0.5f, 0f, 4f))
			.putFloat(76, mcopt.metal.shade.Live.f("mcopt.shade.water.swellFresnel", 1f, 0f, 1f));
		p.putFloat(80, openFar).putFloat(84, mcopt.metal.shade.Live.f("mcopt.shade.water.mirrorCalm", 0.75f, 0.05f, 1f)).putFloat(88, mcopt.metal.shade.Live.f("mcopt.shade.water.calm", CALM, 0.05f, 2f))
			.putFloat(92, mcopt.metal.shade.Live.f("mcopt.shade.water.ripple", RIPPLE, 0f, 3f));
		p.putFloat(96, mcopt.metal.shade.Live.f("mcopt.shade.water.swellRefl", 0.45f, 0f, 1f))
			.putFloat(100, mcopt.metal.shade.Live.f("mcopt.shade.water.glitter", 1.5f, 0f, 3f))
			.putFloat(104, mcopt.metal.shade.Live.f("mcopt.shade.water.glintSharp", 0.3f, 0.1f, 2f))
			.putFloat(108, RTR && !fast ? mcopt.metal.shade.Live.f("mcopt.shade.water.reflTemporal", 0.8f, 0f, 0.95f) : 0f);
		p.putFloat(112, RHIST ? mcopt.metal.shade.Live.f("mcopt.shade.water.reflHistK", 0.85f, 0f, 0.97f) : 0f).putFloat(116, 0f).putFloat(120, 0f)
			.putFloat(124, RHIST ? Math.max(mcopt.metal.shade.Live.f("mcopt.shade.water.reflHistBox", 1f, 0f, 16f), 0.001f) : 0f);
		p.putFloat(128, MIRROR_AA ? mcopt.metal.shade.Live.f("mcopt.shade.water.mirrorAAStrength", 1f, 0f, 4f) : 0f)
			.putFloat(132, mcopt.metal.shade.Live.f("mcopt.shade.water.reflFilter", 1f, 0f, 2f))
			.putFloat(136, ShadeWaterPano.ready() ? mcopt.metal.shade.Live.f("mcopt.shade.water.reflPano", 1f, 0f, 1f) : 0f)
			.putFloat(140, mcopt.metal.shade.Live.f("mcopt.shade.water.causticGain", CAUSTIC_GAIN, 0f, 8f));
		float far = FAR_CODE ? mcopt.metal.shade.terrain.ShadeTerrain.waterFar() : 0f;
		p.putFloat(144, far).putFloat(148, far > 0f ? Math.clamp(mcopt.metal.shade.Live.f("mcopt.shade.water.farBand", 24f), 1f, far - 1f) : 0f)
			.putFloat(152, Integer.getInteger("mcopt.shade.water.devSsr", 0)).putFloat(156, 0f);
		WaterNative.params(state, MemoryUtil.memAddress(p));
	}
}
