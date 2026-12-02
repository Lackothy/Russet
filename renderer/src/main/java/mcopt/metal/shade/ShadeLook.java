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

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import org.joml.Matrix4f;

public final class ShadeLook {
	public static final int SIZE = 1136;
	public static final int VIEW_PROJ = 0, PREV_VIEW_PROJ = 64, CELESTIAL = 128, CLOUD_SHADOW_VP = 192, SUN_GEOM = 256, SUN_ART = 272, AMBIENT_ART = 288,
		BOUNCE = 304, GRADE0 = 320, GRADE1 = 336, GRADE2 = 352, GRADE3 = 368, TONEMAP = 384, OUTPUT = 400, BLOOM = 416, FOG_R = 432, FOG_M = 448,
		FOG_MISC = 464, VL = 480, WET = 496, WIND = 512, CLOUDS0 = 528, CLOUDS1 = 544, WATER_SHADOW = 560, WATER = 576, WATER_ABS = 592, TINT_RECT = 608,
		EYE = 624, SKY_GOLD_H = 640, SKY_GOLD_Z = 656, NIGHT = 672, SSR = 688, CLOCK2 = 704, RENDER_SCALE = 720, EXPOSURE_CFG = 736, DIM_TINT = 752, FLASH = 768,
		DT = 784, TIER = 800, GRADE_IN = 816, GRADE_OUT = 864, GRADE_IN_INV = 912, GRADE_OUT_INV = 960, EXPOSURE_REF = 1008,
		USER0 = 1024, USER1 = 1040, USER2 = 1056, USER3 = 1072, USER4 = 1088,
		LOOK2A = 1104, LOOK2B = 1120;
	static final String U = "mcopt.shade.user.";

	public static final int FEATURE_HDR = 1, FEATURE_BLOOM = 2, FEATURE_AUTO_EXPOSURE = 4, FEATURE_PCSS = 8, FEATURE_STARS = 16, FEATURE_HAZE = 32,
		FEATURE_LIGHT_V2 = 64;

	private static final float[][] KEYS = {
		{-15, 1.00f, 1.00f, 0.80f, 0.88f, 1.16f, 0.74f, 1.30f, 0.130f, 0.30f, 1.5f, -20},
		{-9, 1.00f, 1.00f, 0.84f, 0.86f, 1.20f, 0.82f, 1.32f, 0.120f, 0.15f, 2.0f, -25},
		{-4, 1.00f, 1.00f, 0.86f, 0.84f, 1.22f, 1.10f, 1.34f, 0.110f, 0.05f, 2.5f, -30},
		{0, 1.30f, 0.85f, 1.04f, 0.93f, 1.03f, 1.20f, 1.36f, 0.100f, 1.00f, 5.0f, 40},
		{5, 1.22f, 1.00f, 1.02f, 0.95f, 1.00f, 1.18f, 1.38f, 0.090f, 0.85f, 4.0f, 42},
		{12, 1.12f, 1.00f, 1.01f, 0.97f, 0.99f, 1.14f, 1.40f, 0.085f, 0.55f, 2.5f, 32},
		{25, 1.04f, 1.00f, 0.98f, 0.99f, 1.03f, 1.08f, 1.40f, 0.080f, 0.32f, 1.2f, 15},
		{45, 1.00f, 1.00f, 0.95f, 1.00f, 1.08f, 1.02f, 1.40f, 0.075f, 0.22f, 0.6f, 0},
		{65, 1.00f, 1.00f, 0.95f, 1.00f, 1.10f, 1.00f, 1.42f, 0.075f, 0.18f, 0.5f, -5},
	};
	private static final float[][] SKY_GOLD = {
		{-6, 1.00f, 1.00f, 1.00f, 1.00f, 1.00f, 1.00f},
		{-2, 1.10f, 0.94f, 0.96f, 1.08f, 0.93f, 1.02f},
		{2, 1.16f, 0.97f, 0.84f, 1.12f, 0.94f, 0.98f},
		{8, 1.13f, 0.99f, 0.87f, 1.08f, 0.97f, 0.98f},
		{16, 1.08f, 1.00f, 0.92f, 1.04f, 0.99f, 0.99f},
		{28, 1.03f, 1.00f, 0.97f, 1.01f, 1.00f, 1.00f},
		{40, 1.00f, 1.00f, 1.00f, 1.00f, 1.00f, 1.00f},
	};
	public final float[] skyGold = {1f, 1f, 1f, 1f, 1f, 1f};
	private static final float[][] SKY_ROSE = {{-6, 0f}, {-3, 0.32f}, {0, 0.64f}, {4, 0.70f}, {9, 0.56f}, {16, 0.28f}, {26, 0.07f}, {34, 0f}};
	public float skyRose;
	private static final float[] ROSE_LOOK = {1f, 1.15f, 0.6f};
	static final float ROSE_AMOUNT = 0.25f;
	private static boolean roseOn() {
		return ShadeConfig.flag("mcopt.shade.skyRose", true);
	}
	private static final int K_GAMMA = 1, K_LIGHT = 2, K_AMB = 3, K_SAT = 6, K_CONTRAST = 7, K_BLOOM = 8, K_VL = 9, K_MIST = 10, K_WB = 11;

	private static final float[] PRESET_GAMMA = {1.0f, 1.15f, 0.9f}, PRESET_SAT = {0.08f, 0.14f, 0.02f}, PRESET_CONTRAST = {1.05f, 0.97f, 0.95f},
		PRESET_BLOOM = {1.0f, 1.25f, 0.8f}, PRESET_LAMBDA = {0.55f, 0.40f, 0.70f}, PRESET_INSET = {0.20f, 0.16f, 0.24f}, PRESET_VL = {1.0f, 1.25f, 0.8f},
		PRESET_SPECTRUM = {0.6f, 0.9f, 0.3f};

	static final float MID_IN = 0.18f, MID_OUT = 0.20f, WHITE = 12f, SHOULDER = 0.92f;
	static final float METER_KEY = 0.30f, EV_DOWN = 1.75f, EV_UP = 1.75f, EV_UP_NIGHT = 0.6f, TAU_UP = 0.6f, TAU_DOWN = 2.2f;
	static final float[] HAZE_SIGMA = {0.22e-3f * 0.40f, 0.48e-3f * 0.40f, 1.0e-3f * 0.40f};
	static final float MIST_SCALE = 0.35f;
	public static final float HAZE_H = 48f, HAZE_BASE = 16f, MIST_H = 10f, MIST_BASE = 4f, MIST_ALBEDO = 0.9f, SEA = 63f;
	static final float SUN_RADIUS = (float) Math.toRadians(1.0), MOON_RADIUS = (float) Math.toRadians(0.65);

	public void putHdrCurve(ByteBuffer b, float peak) {
		double white = WHITE * Math.sqrt(peak), a = this.contrast, d = SHOULDER;
		double ma = Math.pow(MID_IN, a), mad = Math.pow(MID_IN, a * d);
		double curveB = (Math.pow(white, a) / peak - ma / MID_OUT) / (Math.pow(white, a * d) - mad);
		b.putFloat((float) curveB).putFloat((float) (ma / MID_OUT - mad * curveB));
	}

	public float elevation, rising, chromaGamma, lightMul, saturation, contrast, bloomMix, vlStrength, mistSigma, whiteBalance;
	public final float[] ambientTint = new float[3], wbGain = new float[3];
	public float toneB, toneBeta, inset, exposureRef;
	public float starBrightness, moonPhaseAngle, borderRadius;
	private float eyeSky = 1f;
	public float outdoor = 1f;
	public static volatile boolean caveAirOff;
	private static volatile float leanBorderStart;

	public static float leanBorderStart() {
		return leanBorderStart;
	}
	private final Matrix4f scratchMat = new Matrix4f();
	private final float[] scratchGold = new float[7];
	public float goldenMist;
	private int vlAirFrame = -100;
	float rainFog;
	private final float[] waterTint = new float[4];
	private final float[][] gradeIn = new float[3][3], gradeOut = new float[3][3], gradeInInv = new float[3][3], gradeOutInv = new float[3][3];
	private final Matrix4f celestial = new Matrix4f();
	private boolean snapExposure = true;
	private boolean snapped;
	private float dt;
	private int features;
	private int frames;

	float dt() {
		return this.dt;
	}

	boolean snapped() {
		return this.snapped;
	}

	public void snapExposure() {
		this.snapExposure = true;
	}

	public void markVlAir() {
		this.vlAirFrame = this.frames;
	}

	public void update(ShadeFrame f, int moonPhaseIndex, float dtSeconds) {
		this.frames++;
		ShadeSettings.sync();
		this.dt = Math.max(0f, Math.min(dtSeconds, 0.25f));
		int look = ShadeSettings.look();
		float sunY = Math.max(-1f, Math.min(1f, f.sunDir.y));
		this.elevation = (float) Math.toDegrees(Math.asin(sunY));
		this.rising = f.dayTime > 0.5f ? 1f : -1f;
		float[] k = keyframe(this.elevation);
		float rain = f.rain, thunder = f.thunder;
		this.chromaGamma = k[K_GAMMA] * PRESET_GAMMA[look];
		this.lightMul = k[K_LIGHT];
		for (int i = 0; i < 3; i++) this.ambientTint[i] = k[K_AMB + i];
		this.saturation = k[K_SAT] + PRESET_SAT[look];
		this.contrast = k[K_CONTRAST] * PRESET_CONTRAST[look];
		this.bloomMix = k[K_BLOOM] * PRESET_BLOOM[look];
		this.vlStrength = k[K_VL] * PRESET_VL[look];
		this.mistSigma = k[K_MIST];
		this.whiteBalance = k[K_WB];
		float lowSun = smooth(-12f, -2f, this.elevation) * (1f - smooth(15f, 35f, this.elevation));
		if (this.rising > 0f) {
			this.mistSigma *= 1f + 0.6f * Live.f(U + "morningMist", 1f, 0f, 3f) * lowSun;
			this.whiteBalance -= 10f * lowSun;
			this.saturation -= 0.04f * lowSun;
		} else {
			this.mistSigma *= 1f - 0.1f * lowSun;
			this.whiteBalance += 8f * lowSun;
		}
		// (2026-11 godrays, C4) the golden-hour mist toward Photon's: its Mie density by the time of day (x 1e-3 / block at the mist's
		// base: 7 in the morning, 5 in the evening, from about -6 to 12 degrees of sun, 0.1 at noon, plus 2 in the blue hour; its
		// midnight term is left out, nights stay as they were), times mcopt.shade.vl.goldenMist (live, 0..1.5; 0 = as before, 1 =
		// Photon's own density), never below ours (noon keeps ours). Only while the VL air mode cuts it with the shadows of hills,
		// trees and clouds (it ran last frame): unshadowed, denser mist is a veil. Rain and the player's mist multiply it below.
		// Portions adapted from Photon Shaders by Benjamin Stott ("sixthsurge"), MIT License, commit 26c2906e (full text:
		// LICENSES/MIT-Photon.txt): program/c0_vl.vsh (air_fog_mie_coeff: the densities and the blue hour) and shaders.properties
		// (the time uniforms me_fade, me_weight, time_sunrise, time_noon, time_sunset)
		// (2026-11 clouds: 1.2 -> 1.0, Photon's own density. Gael wants Photon's golden hour; at 1.2, and 7 in the morning, the mist
		// veiled the whole low sky and the clouds into one peach haze; the shafts stay, run at-e)
		// (1.2.9, Gael 2026-11-23 "the fog is excessive": 1.0 -> 0.5, and back to the day's by 30 degrees of sun instead of ~50, below;
		// measured against Photon MIT at his lake: the near field keeps its contrast, the far land still melts into the morning haze)
		float gm = this.frames - this.vlAirFrame <= 2 ? Live.f("mcopt.shade.vl.goldenMist", 0.5f, 0f, 1.5f) : 0f;
		this.goldenMist = gm;
		if (gm > 0f) {
			float mistEnd = Live.f("mcopt.shade.vl.goldenMistEnd", 30f, 12f, 90f);
			float fade = sunY < 0.18f ? 0.37f + 1.2f * Math.max(0f, -sunY) : 1f / ((float) Math.sin(Math.toRadians(mistEnd)) - 0.18f);
			float me = Math.max(0f, Math.min(1f, 1f - fade * Math.abs(sunY - 0.18f)));
			me *= me;
			float blue = linearStep(0.05f, 1f, (float) Math.exp(-190.0 * (sunY + 0.07283) * (sunY + 0.07283)));
			float photon = (this.rising > 0f ? 7f : 5f) * me + (sunY > 0f ? 0.1f * (1f - me) : 0f) + 2f * blue;
			this.mistSigma = Math.max(this.mistSigma, gm * photon / MIST_SCALE);
		}
		float[] sg = SKY_GOLD[SKY_GOLD.length - 1];
		if (this.elevation <= SKY_GOLD[0][0]) sg = SKY_GOLD[0];
		for (int i = 0; i + 1 < SKY_GOLD.length; i++) {
			if (this.elevation >= SKY_GOLD[i][0] && this.elevation < SKY_GOLD[i + 1][0]) {
				float t = (this.elevation - SKY_GOLD[i][0]) / (SKY_GOLD[i + 1][0] - SKY_GOLD[i][0]);
				sg = this.scratchGold;
				for (int c = 1; c < 7; c++) sg[c] = SKY_GOLD[i][c] + (SKY_GOLD[i + 1][c] - SKY_GOLD[i][c]) * t;
				break;
			}
		}
		float goldK = (this.rising > 0f ? 0.7f : 1f) * (1f - rain) * Live.f(U + "sunset", 1f, 0f, 2f);
		for (int c = 0; c < 6; c++) this.skyGold[c] = 1f + (sg[c + 1] - 1f) * goldK;
		float rose = 0f;
		for (int i = 0; i + 1 < SKY_ROSE.length; i++) {
			if (this.elevation >= SKY_ROSE[i][0] && this.elevation < SKY_ROSE[i + 1][0]) {
				float t = (this.elevation - SKY_ROSE[i][0]) / (SKY_ROSE[i + 1][0] - SKY_ROSE[i][0]);
				rose = SKY_ROSE[i][1] + (SKY_ROSE[i + 1][1] - SKY_ROSE[i][1]) * t;
				break;
			}
		}
		this.skyRose = roseOn() ? rose * goldK * ROSE_LOOK[look] * Live.f("mcopt.shade.skyRoseAmount", ROSE_AMOUNT, 0f, 2f) : 0f;
		ShadeSky.sunsetArt = ShadeConfig.flag("mcopt.shade.sunsetArt", true);
		float rainFog = rain * Live.f(U + "rainFog", 1f, 0f, 3f);
		this.rainFog = rainFog;
		float night = 1f - smooth(-10f, -2f, this.elevation);
		this.saturation += (Math.max(this.saturation, 1f) - this.saturation) * night;
		this.saturation *= 1f - 0.25f * rain;
		this.contrast -= 0.08f * rain;
		this.bloomMix += 0.03f * rain;
		this.mistSigma *= 1f + 4f * rainFog;
		this.whiteBalance -= 10f * rain;
		this.lightMul *= 1f - 0.1f * thunder;
		this.outdoor = Live.b("mcopt.shade.caveGrade", true) ? smooth(0f, 0.5f, this.eyeSky) : 1f;
		if (this.outdoor < 1f) {
			float[] day = keyframe(45f);
			float in = 1f - this.outdoor;
			this.whiteBalance += (day[K_WB] - this.whiteBalance) * in;
			this.contrast += (day[K_CONTRAST] * PRESET_CONTRAST[look] - this.contrast) * in;
			this.saturation += (day[K_SAT] + PRESET_SAT[look] - this.saturation) * in;
			this.bloomMix += (day[K_BLOOM] * PRESET_BLOOM[look] - this.bloomMix) * in;
		}
		this.saturation *= ShadeSettings.saturation();
		this.contrast *= Live.f(U + "contrast", 1f, 0.7f, 1.4f);
		this.bloomMix *= ShadeSettings.bloom();
		this.mistSigma *= Live.f(U + "mist", 1f, 0f, 3f);
		this.chromaGamma *= Live.f(U + "sunColor", 1f, 0.5f, 1.6f);
		this.whiteBalance += Live.f(U + "temperature", 0f, -60f, 60f);
		float lightK = f.sky.sunLight ? Live.f(U + "sunLight", 1f, 0.2f, 3f) : Live.f(U + "moonLight", 1f, 0.2f, 4f);
		float skyK = Live.f(U + "skyLight", 1f, 0.2f, 3f);
		for (int i = 0; i < 3; i++) this.ambientTint[i] *= skyK;
		if (f.naturalLighting > 0f) lightK *= 1f + 0.35f * f.naturalLighting;
		gradeLight(f.sky.light, f.sky.sunLight ? this.chromaGamma : 1f, this.lightMul * lightK);
		look2Pre(f, rain);
		float mired = 1e6f / 6504f + this.whiteBalance;
		float[] target = blackbody(1e6f / Math.max(mired, 20f)), d65 = blackbody(6504f);
		for (int i = 0; i < 3; i++) this.wbGain[i] = 1f + (target[i] / d65[i] - 1f) * 0.5f;
		float l = luma(this.wbGain[0], this.wbGain[1], this.wbGain[2]);
		for (int i = 0; i < 3; i++) this.wbGain[i] /= l;
		float a = this.contrast, d = SHOULDER;
		double wa = Math.pow(WHITE, a), ma = Math.pow(MID_IN, a), wad = Math.pow(WHITE, a * d), mad = Math.pow(MID_IN, a * d);
		this.toneB = (float) ((wa / 1.0 - ma / MID_OUT) / (wad - mad));
		this.toneBeta = (float) (ma / MID_OUT - mad * this.toneB);
		this.inset = PRESET_INSET[look];
		float sIn = Math.max(0.05f, this.saturation * (1f - this.inset));
		float sOut = 1f / (1f - 0.6f * this.inset);
		satMatrix(sIn, this.gradeIn);
		for (int r = 0; r < 3; r++) for (int c = 0; c < 3; c++) this.gradeIn[r][c] *= this.wbGain[c];
		satMatrix(sOut, this.gradeOut);
		invert(this.gradeIn, this.gradeInInv);
		invert(this.gradeOut, this.gradeOutInv);
		this.exposureRef = f.exposure * (float) Math.pow(2, ShadeSettings.ev() + Live.f(U + "nightEv", 0f, -2f, 3f) * night - 0.7f * rain * this.outdoor
			+ this.l2Ev * this.outdoor);
		this.eyeSky += (f.eyeSkyLight / 15f - this.eyeSky) * (1f - (float) Math.exp(-this.dt / 1.5f));
		this.starBrightness = f.starBrightness * (1f - rain) * Live.f(U + "stars", 1f, 0f, 4f);
		this.moonPhaseAngle = (float) Math.toRadians(45.0 * Math.floorMod(moonPhaseIndex, 8));
		float t = (float) Math.toRadians(ShadeSky.SUN_TILT);
		float px = 0f, py = (float) -Math.sin(t), pz = (float) Math.cos(t);
		float sx = f.sunDir.x, sy = f.sunDir.y, sz = f.sunDir.z;
		float ex = py * sz - pz * sy, ey = pz * sx - px * sz, ez = px * sy - py * sx;
		this.celestial.set(sx, sy, sz, 0, ex, ey, ez, 0, px, py, pz, 0, 0, 0, 0, 1);
		this.borderRadius = f.fogRenderStart < f.fogRenderEnd && f.fogRenderEnd < 1e5f ? Math.max(f.fogRenderEnd - 8f, 16f) : 0f;
		int bits = 0;
		if (ShadeConfig.HDR) bits |= FEATURE_HDR;
		if (ShadeConfig.BLOOM) bits |= FEATURE_BLOOM;
		if (ShadeConfig.AUTO_EXPOSURE) bits |= FEATURE_AUTO_EXPOSURE;
		boolean pcss = Live.b("mcopt.shade.pcss", ShadeConfig.PCSS)
			&& (!mcopt.metal.shade.shadow.ShadowPass.lightIsMoon() || Live.b("mcopt.shade.nightPcss", false));
		if (pcss) bits |= FEATURE_PCSS;
		if (Live.b("mcopt.shade.stars", ShadeConfig.STARS)) bits |= FEATURE_STARS;
		if (Live.b("mcopt.shade.haze", ShadeConfig.HAZE)) bits |= FEATURE_HAZE;
		if (Live.b("mcopt.shade.light2", ShadeConfig.LIGHT2)) bits |= FEATURE_LIGHT_V2;
		this.features = bits;
	}

	public void pack(ByteBuffer out, ShadeFrame f) {
		ByteBuffer b = out.duplicate().order(ByteOrder.LITTLE_ENDIAN);
		this.scratchMat.translation(-f.jitterX, -f.jitterY, 0f).mul(f.viewProj).get(VIEW_PROJ, b);
		this.scratchMat.translation(-f.prevJitterX, -f.prevJitterY, 0f).mul(f.prevViewProj).get(PREV_VIEW_PROJ, b);
		this.celestial.get(CELESTIAL, b);
		this.scratchMat.identity().get(CLOUD_SHADOW_VP, b);
		put4(b, WATER_SHADOW, mcopt.metal.shade.water.ShadeWater.shadowSoft(), mcopt.metal.shade.dh.ShadeDh.LOADED
			? mcopt.metal.shade.dh.ShadeDh.directFlag(ShadeConfig.HDR && ShadePost.active() && !ShadeBindings.fallback()) : 0f,
			mcopt.metal.shade.water.ShadeWater.shadowContact(),
			Math.max(mcopt.metal.shade.vl.VlConfig.live("mcopt.shade.water.torchCaustics", 1f), 0f));
		put4(b, SUN_GEOM, (float) Math.toRadians(ShadeSky.SUN_TILT), SUN_RADIUS * Live.f(U + "sunSize", 1f, 0.3f, 4f), MOON_RADIUS * Live.f(U + "moonSize", 1f, 0.3f, 4f),
			(float) Math.toRadians(this.elevation));
		float[] l = f.sky.light;
		put4(b, SUN_ART, l[0], l[1], l[2], 1f);
		put4(b, AMBIENT_ART, this.ambientTint[0], this.ambientTint[1], this.ambientTint[2], 0.06f * (1f - 0.7f * f.rain) * Live.f(U + "bounce", 1f, 0f, 4f) * this.l2Bounce);
		put4(b, BOUNCE, 0.62f, 0.56f, 0.44f, 0f);
		put4(b, GRADE0, 0f, this.saturation, (ShadeSettings.look() == 1 ? 0.18f : 0.10f) * Live.f(U + "vibrance", 1f, 0f, 4f), ShadeSettings.clarity());
		put4(b, GRADE1, this.wbGain[0], this.wbGain[1], this.wbGain[2], 0.55f * Live.f(U + "purkinje", 1f, 0f, 2f));
		put4(b, GRADE2, 0f, 0f, 0f, 0.0025f);
		put4(b, GRADE3, 1f, 1f, 1f, this.inset);
		put4(b, TONEMAP, this.contrast, SHOULDER, this.toneB, this.toneBeta);
		float inverseMax = Math.min(0.80f, 0.95f / (this.toneB * SHOULDER));
		put4(b, OUTPUT, 1f, 1f, 1f, inverseMax);
		put4(b, BLOOM, this.bloomMix, PRESET_SPECTRUM[ShadeSettings.look()], 0.06f * (1f + f.rain),
			Math.min(Math.max(mcopt.metal.shade.vl.VlConfig.live("mcopt.shade.water.falls", 1f), 0f), 2f));
		float haze = (1f + 1.0f * this.rainFog) * ShadeSettings.haze();
		put4(b, FOG_R, HAZE_SIGMA[0] * haze, HAZE_SIGMA[1] * haze, HAZE_SIGMA[2] * haze, HAZE_H);
		put4(b, FOG_M, this.mistSigma * 1e-3f * MIST_SCALE, MIST_H * (1f + 2f * this.rainFog), SEA + MIST_BASE, MIST_ALBEDO + (0.6f - MIST_ALBEDO) * f.rain);
		double glowBell = Math.exp(-Math.pow((this.elevation + 1.0) / 2.5, 2.0));
		double glow = 0.6 * (1f - f.rain) * glowBell;
		// (2026-11 godrays, C4) with the golden-hour mist (goldenMist, see update) Photon's evening glow too: up to 2 x goldenMist
		// around a sun 1 degree below the horizon (x3 at goldenMist 1, ours x1.6), whichever is more. Adapted from Photon Shaders by
		// Benjamin Stott ("sixthsurge"), MIT License, commit 26c2906e: include/fog/air_fog_vl.glsl (evening_glow)
		if (this.goldenMist > 0f) {
			double sy = Math.sin(Math.toRadians(this.elevation));
			glow = Math.max(glow, (1f - f.rain) * this.goldenMist * 2.0 * linearStep(0.05f, 1f, (float) Math.exp(-300.0 * (sy + 0.02) * (sy + 0.02))));
		}
		float border = Live.f(U + "borderFog", 0.78f, 0.3f, 0.97f);
		float borderFrac = this.rainFog > 0f ? border - 0.18f * this.rainFog * (border / 0.78f) : border;
		leanBorderStart = this.borderRadius > 0f ? Math.max(0f, borderFrac * this.borderRadius - 1f) : 0f;
		put4(b, FOG_MISC, SEA + HAZE_BASE, borderFrac, this.borderRadius,
			(float) glow * Live.f(U + "eveningGlow", 1f, 0f, 3f));
		ShadeSettings.waterTint(this.waterTint);
		put4(b, VL, this.waterTint[0], this.waterTint[1], this.waterTint[2], this.waterTint[3]);
		put4(b, EYE, Math.max(mcopt.metal.shade.vl.VlConfig.live("mcopt.shade.caveFog", 0.5f), 0f),
			Math.min(Math.max(mcopt.metal.shade.vl.VlConfig.live("mcopt.shade.water.caveSky", 0.5f), 0f), 1f),
			Math.min(Math.max(mcopt.metal.shade.vl.VlConfig.live("mcopt.shade.water.caveRipples", 1f), 0f), 1f), this.eyeSky);
		put4(b, SKY_GOLD_H, this.skyGold[0], this.skyGold[1], this.skyGold[2], ShadeSky.sunsetArt ? 1f : 0f);
		put4(b, SKY_GOLD_Z, this.skyGold[3], this.skyGold[4], this.skyGold[5], this.skyRose);
		put4(b, NIGHT, this.starBrightness, Live.f(U + "milkyWay", 1f, 0f, 4f), 0f, this.moonPhaseAngle);
		put4(b, RENDER_SCALE, f.renderScale, (float) (Math.log(f.mipScale) / Math.log(2)), f.width, f.height);
		float nightUp = EV_UP - (EV_UP - EV_UP_NIGHT) * (1f - smooth(-10f, -2f, this.elevation)) * this.outdoor;
		float speed = Live.f(U + "exposureSpeed", 1f, 0.2f, 5f);
		float tauUp = TAU_UP, tauDown = TAU_DOWN;
		if (f.naturalLighting > 0f) {
			float blend = Math.min(f.naturalLighting, 1f), extra = Math.max(f.naturalLighting - 1f, 0f);
			nightUp += blend * (0.75f - 0.4f * extra - nightUp);
			tauUp += blend * (2.5f + extra - tauUp);
			tauDown += blend * (0.45f - 0.1f * extra - tauDown);
		}
		put4(b, EXPOSURE_CFG, EV_DOWN, nightUp, tauUp / speed, tauDown / speed);
		put4(b, DT, this.dt, f.gameTimeSeconds, 0f, this.rising);
		boolean caveAir = !"false".equalsIgnoreCase(System.getProperty("mcopt.shade.caveAir", "true").trim());
		boolean caveSun = caveAir && !"false".equalsIgnoreCase(System.getProperty("mcopt.shade.caveAir.sun", "true").trim());
		float airSky = caveAir ? smooth(2f / 15f, 10f / 15f, this.eyeSky) : 1f;
		caveAirOff = caveSun && airSky <= 0f;
		put4(b, CLOCK2, f.skyTime, airSky, caveAir ? 1f : 0f, caveSun ? airSky : 1f);
		b.putInt(TIER, ShadeConfig.TIER).putInt(TIER + 4, this.features).putInt(TIER + 8, ShadeSettings.look()).putInt(TIER + 12, f.debug);
		putRows(b, GRADE_IN, this.gradeIn);
		putRows(b, GRADE_OUT, this.gradeOut);
		putRows(b, GRADE_IN_INV, this.gradeInInv);
		putRows(b, GRADE_OUT_INV, this.gradeOutInv);
		boolean autoExposure = ShadeConfig.AUTO_EXPOSURE && !"fixed".equals(Live.s("mcopt.shade.exposure", "auto"));
		float lambda = autoExposure ? Math.min(PRESET_LAMBDA[ShadeSettings.look()] * Live.f(U + "autoExposure", 1f, 0f, 2f), 1f) * this.l2Lambda : 0f;
		put4(b, EXPOSURE_REF, this.exposureRef, lambda, METER_KEY, this.snapExposure ? 1f : 0f);
		this.snapped = this.snapExposure;
		this.snapExposure = false;
		put4(b, USER0, SUN_RADIUS * Live.f(U + "shadowSoftness", 1f, 0.25f, 4f), 0.12f * Live.f(U + "vignette", 1f, 0f, 4f),
			Live.f(U + "leafLight", 1f, 0f, 3f), Live.f(U + "emissive", 1f, 0f, 3f));
		put4(b, USER1, ShadeSettings.reflect(), ShadeSettings.ssr() ? 1f : 0f, Live.f(U + "foam", 1f, 0f, 3f), Live.f(U + "refraction", 1f, 0f, 3f));
		put4(b, USER2, Live.f(U + "glint", 1f, 0f, 3f), Live.f("mcopt.shade.beaconBrightness", 1f, 1f, 8f),
			mcopt.metal.shade.water.ShadeWater.dhSwell, Live.f("mcopt.shade.water.swellRefl", 0.45f, 0f, 1f));
		put4(b, USER3, f.naturalLighting, ShadePbr.strength("normal"), ShadePbr.strength("specular"), ShadePbr.strength("emission"));
		put4(b, USER4, Live.b("mcopt.shade.skyHaze", true) ? Live.f("mcopt.shade.skyHazeMode", 2f, 0f, 2f) : 0f, Live.b("mcopt.shade.sun", true) ? 0f : Live.f("mcopt.shade.sunTexGain", 15f, 1f, 400f),
			Math.round(Live.f("mcopt.shade.clouds.fogBlend", 3f, 0f, 3f)), Live.f("mcopt.shade.mistSun", 1f, 0.25f, 4f));
		put4(b, LOOK2A, this.l2Sheen, this.l2Face, Look2.v("sheenHue", 0.75f, 0f, 1f), Look2.v("nearEnd", 80f, 0f, 512f));
		put4(b, LOOK2B, this.l2Sky[0], this.l2Sky[1], this.l2Sky[2], Live.f("mcopt.shade.shadowMinBlur", 0.1f, 0f, 0.5f));
		mcopt.metal.shade.weather.ShadeWeather.pack(b);
	}

	private float l2Bounce = 1f, l2Ev = 0f, l2Lambda = 1f, l2Sheen = 0f, l2Face = 0f;
	private final float[] l2Sky = {1f, 1f, 1f}, l2Tint = new float[3];

	private void look2Pre(ShadeFrame f, float rain) {
		this.l2Bounce = 1f;
		this.l2Ev = 0f;
		this.l2Lambda = 1f;
		this.l2Sheen = 0f;
		this.l2Face = 0f;
		this.l2Sky[0] = this.l2Sky[1] = this.l2Sky[2] = 1f;
		Look2.blueHour = 0f;
		Look2.SKY_GAIN[0] = Look2.SKY_GAIN[1] = Look2.SKY_GAIN[2] = 1f;
		if (!Look2.on() || f.dimension != ShadeFrame.DIM_OVERWORLD) return;
		float e = this.elevation, sunY = (float) Math.sin(Math.toRadians(e));
		boolean sun = f.sky.sunLight;
		float day = smooth(-6f, 6f, e);
		float kt = Look2.k("sunTint");
		if (sun && kt > 0f) {
			Look2.sunTint(sunY, kt * (1f - rain), this.l2Tint);
			for (int i = 0; i < 3; i++) f.sky.light[i] *= this.l2Tint[i];
		}
		float kw = Look2.k("noonWarm");
		if (sun && kw > 0f) gradeLight(f.sky.light, 1f + Look2.v("noonGamma", 0.25f, 0f, 0.8f) * kw * day * (1f - rain), 1f);
		float kd = Look2.k("shade") * day * (1f - rain);
		if (sun && kd > 0f) for (int i = 0; i < 3; i++) f.sky.light[i] *= 1f + (Look2.v("daySun", 1.2f, 0.5f, 2f) - 1f) * kd;
		if (kw > 0f) this.whiteBalance += Look2.v("dayWarm", 22f, -30f, 50f) * kw * day * (1f - rain) * this.outdoor;
		float ks = Look2.k("shade") * day;
		if (ks > 0f) {
			float amb = 1f + (Look2.v("skyFill", 0.55f, 0.2f, 1f) - 1f) * ks;
			float[] warm = {Look2.v("fillR", 1.05f, 0.5f, 1.5f), 1f, Look2.v("fillB", 0.84f, 0.5f, 1.5f)};
			for (int i = 0; i < 3; i++) this.ambientTint[i] *= amb * (1f + (warm[i] - 1f) * ks);
			this.l2Bounce = 1f + (Look2.v("bounceFill", 0.6f, 0f, 1f) - 1f) * ks;
			this.l2Face = Look2.v("sideFace", 0.12f, 0f, 0.4f) * ks;
		}
		float kx = Look2.k("exposure");
		if (kx > 0f) {
			float w = smooth(Look2.v("eveningFrom", 30f, 5f, 60f), 3f, e) * smooth(-8f, 2f, e) * (this.rising > 0f ? Look2.v("morning", 0f, 0f, 1f) : 1f) * kx;
			this.l2Ev = -Look2.v("evening", 0.6f, 0f, 3f) * w * (1f - 0.5f * rain);
			this.l2Lambda = 1f - Look2.v("eveningMeter", 0.5f, 0f, 1f) * Math.min(w, 1f);
			this.contrast *= 1f + Look2.v("contrast", 0.03f, -0.2f, 0.3f) * kx * day * this.outdoor;
			this.l2Lambda *= 1f - (1f - Look2.v("dayMeter", 0.5f, 0f, 1f)) * day * kx;
			this.l2Ev += Look2.v("dayEv", 0.3f, -1f, 1f) * smooth(25f, 50f, e) * kx;
			this.l2Lambda = 1f - (1f - this.l2Lambda) * this.outdoor;
		}
		float kr = Look2.k("rain") * rain * this.outdoor;
		if (kr > 0f) {
			this.saturation *= 1f + Look2.v("rainSat", 0.45f, 0f, 1.5f) * kr;
			this.whiteBalance -= Look2.v("rainCool", 16f, -30f, 60f) * kr;
			this.l2Ev -= Look2.v("rainEv", 0.35f, 0f, 1.5f) * kr;
		}
		float ky = Look2.k("sky");
		if (ky > 0f) {
			float dw = smooth(8f, 25f, e) * (1f - rain) * ky;
			float bh = (float) Math.exp(-Math.pow((e + Look2.v("blueHourAt", 3.5f, 0f, 10f)) / 2.8f, 2.0)) * (1f - rain) * ky;
			float[] dg = {Look2.v("skyR", 0.86f, 0.3f, 1.5f), Look2.v("skyG", 0.78f, 0.3f, 1.5f), Look2.v("skyB", 0.74f, 0.3f, 1.5f)};
			float[] bg = {Look2.v("blueR", 0.55f, 0.1f, 1.5f), Look2.v("blueG", 0.62f, 0.1f, 1.5f), Look2.v("blueB", 1.25f, 0.1f, 2f)};
			for (int i = 0; i < 3; i++) this.l2Sky[i] = (1f + (dg[i] - 1f) * dw) * (1f + (bg[i] - 1f) * Math.min(bh, 1f));
			this.skyRose *= 1f - Math.min(bh, 1f);
			for (int c = 0; c < 6; c++) this.skyGold[c] = 1f + (this.skyGold[c] - 1f) * (1f - Math.min(bh, 1f));
			for (float[] h : f.sky.horizon) for (int i = 0; i < 3; i++) h[i] *= this.l2Sky[i];
			Look2.blueHour = Math.min(bh, 1f);
		}
		for (int i = 0; i < 3; i++) Look2.SKY_GAIN[i] = this.l2Sky[i];
		// 4. foliage sheen: grass, plants and leaves glow against the sun. A Henyey-Greenstein lobe (g 0.5) of the angle between the view
		// and the light, gated off when the sun is behind the camera; for this frame's view axis (the screen's centre: one value for every
		// pixel, the lobe is broad), times the sun's colour, shadow and sky gate per pixel in shadeLit2. After Photon Shaders by Benjamin
		// Stott ("sixthsurge"), MIT License, commit 26c2906e: include/lighting/diffuse_lighting.glsl sss_approx (the sheen term:
		// 0.8 x henyey_greenstein_phase(-LoV, 0.5) x linear_step(-0.8, -0.2, -LoV)); plants x1, leaves x0.5 as its material.glsl
		float kh = Look2.k("sheen");
		if (sun && kh > 0f) {
			org.joml.Matrix4f vp = f.viewProj;
			float fx = vp.m03(), fy = vp.m13(), fz = vp.m23(), fl = (float) Math.sqrt(fx * fx + fy * fy + fz * fz);
			float[] ld = f.sky.lightDir;
			float mu = fl > 0f ? (fx * ld[0] + fy * ld[1] + fz * ld[2]) / fl : 0f;
			float g = Look2.v("sheenG", 0.5f, 0f, 0.9f), x = 1f + g * g - 2f * g * mu;
			float hg = 0.0795775f * (1f - g * g) / (float) Math.pow(Math.max(x, 1e-4f), 1.5);
			this.l2Sheen = Look2.v("sheenGain", 0.55f, 0f, 4f) * kh * hg * linearStep(-0.8f, -0.2f, mu) * (1f - rain) * smooth(-2f, 4f, e);
		}
	}

	public float hazeSigmaLuma(ShadeFrame f) {
		return luma(HAZE_SIGMA[0], HAZE_SIGMA[1], HAZE_SIGMA[2]) * (1f + 1.0f * this.rainFog) * ShadeSettings.haze();
	}

	public float mistSigmaBlock() {
		return this.mistSigma * 1e-3f * MIST_SCALE;
	}

	public float mistHeight(ShadeFrame f) {
		return MIST_H * (1f + 2f * this.rainFog);
	}

	public float vlFactor() {
		if (this.elevation < -4f) return PRESET_VL[ShadeSettings.look()];
		return 0.55f + 0.53f * Math.min(this.vlStrength, 1.25f);
	}

	static float[] keyframe(float e) {
		int n = KEYS.length;
		float[] out = new float[KEYS[0].length];
		if (e <= KEYS[0][0]) return KEYS[0].clone();
		if (e >= KEYS[n - 1][0]) return KEYS[n - 1].clone();
		int i = 0;
		while (KEYS[i + 1][0] < e) i++;
		float t = (e - KEYS[i][0]) / (KEYS[i + 1][0] - KEYS[i][0]);
		float[] p0 = KEYS[Math.max(i - 1, 0)], p1 = KEYS[i], p2 = KEYS[i + 1], p3 = KEYS[Math.min(i + 2, n - 1)];
		for (int c = 1; c < out.length; c++) {
			boolean colour = c >= K_AMB && c < K_AMB + 3;
			float a0 = colour ? (float) Math.sqrt(p0[c]) : p0[c], a1 = colour ? (float) Math.sqrt(p1[c]) : p1[c];
			float a2 = colour ? (float) Math.sqrt(p2[c]) : p2[c], a3 = colour ? (float) Math.sqrt(p3[c]) : p3[c];
			float v = catmullRom(a0, a1, a2, a3, t);
			v = Math.max(Math.min(a1, a2), Math.min(Math.max(a1, a2), v));
			out[c] = colour ? v * v : v;
		}
		out[0] = e;
		return out;
	}

	private static float catmullRom(float p0, float p1, float p2, float p3, float t) {
		float t2 = t * t, t3 = t2 * t;
		return 0.5f * (2f * p1 + (p2 - p0) * t + (2f * p0 - 5f * p1 + 4f * p2 - p3) * t2 + (3f * p1 - p0 - 3f * p2 + p3) * t3);
	}

	static void gradeLight(float[] c, float gamma, float mul) {
		float y = luma(c[0], c[1], c[2]);
		if (y <= 0f) return;
		float q0 = (float) Math.pow(Math.max(c[0] / y, 0f), gamma), q1 = (float) Math.pow(Math.max(c[1] / y, 0f), gamma), q2 = (float) Math.pow(Math.max(c[2] / y, 0f), gamma);
		float ql = luma(q0, q1, q2);
		if (ql <= 0f) return;
		float s = y * mul / ql;
		c[0] = q0 * s;
		c[1] = q1 * s;
		c[2] = q2 * s;
	}

	static void satMatrix(float s, float[][] m) {
		float[] w = {0.2126f, 0.7152f, 0.0722f};
		for (int r = 0; r < 3; r++) for (int c = 0; c < 3; c++) m[r][c] = (1f - s) * w[c] + (r == c ? s : 0f);
	}

	static void invert(float[][] m, float[][] out) {
		float a = m[0][0], b = m[0][1], c = m[0][2], d = m[1][0], e = m[1][1], f = m[1][2], g = m[2][0], h = m[2][1], i = m[2][2];
		float A = e * i - f * h, B = -(d * i - f * g), C = d * h - e * g;
		float det = a * A + b * B + c * C;
		float inv = Math.abs(det) > 1e-12f ? 1f / det : 0f;
		out[0][0] = A * inv; out[0][1] = -(b * i - c * h) * inv; out[0][2] = (b * f - c * e) * inv;
		out[1][0] = B * inv; out[1][1] = (a * i - c * g) * inv; out[1][2] = -(a * f - c * d) * inv;
		out[2][0] = C * inv; out[2][1] = -(a * h - b * g) * inv; out[2][2] = (a * e - b * d) * inv;
	}

	static float[] blackbody(float kelvin) {
		double[] lam = {610e-9, 550e-9, 465e-9};
		float[] out = new float[3];
		for (int i = 0; i < 3; i++) out[i] = (float) (1.0 / (Math.pow(lam[i], 5) * (Math.exp(1.4388e-2 / (lam[i] * kelvin)) - 1.0)));
		float l = luma(out[0], out[1], out[2]);
		for (int i = 0; i < 3; i++) out[i] /= l;
		return out;
	}

	public float[] display(float[] x) {
		float[] c = new float[3];
		for (int r = 0; r < 3; r++) c[r] = Math.max(0f, this.gradeIn[r][0] * x[0] + this.gradeIn[r][1] * x[1] + this.gradeIn[r][2] * x[2]);
		for (int r = 0; r < 3; r++) {
			double xa = Math.pow(Math.max(c[r], 1e-7), this.contrast), xad = Math.pow(Math.max(c[r], 1e-7), this.contrast * SHOULDER);
			c[r] = (float) Math.min(1.0, xa / (xad * this.toneB + this.toneBeta));
		}
		float[] y = new float[3];
		for (int r = 0; r < 3; r++) y[r] = Math.max(0f, this.gradeOut[r][0] * c[0] + this.gradeOut[r][1] * c[1] + this.gradeOut[r][2] * c[2]);
		return y;
	}

	public float[] ldrToHdr(float r, float g, float b) {
		float[] s = {r, g, b}, y = new float[3], c = new float[3], x = new float[3];
		for (int i = 0; i < 3; i++) {
			float v = Math.min(Math.max(s[i], 0f), 1f);
			s[i] = v <= 0.04045f ? v / 12.92f : (float) Math.pow((v + 0.055f) / 1.055f, 2.4f);
		}
		float max = Math.min(0.80f, 0.95f / (this.toneB * SHOULDER));
		for (int i = 0; i < 3; i++) y[i] = Math.min(max, Math.max(0f, this.gradeOutInv[i][0] * s[0] + this.gradeOutInv[i][1] * s[1] + this.gradeOutInv[i][2] * s[2]));
		for (int i = 0; i < 3; i++) {
			double yy = y[i], bb = this.toneB, d = SHOULDER, beta = this.toneBeta;
			double u = (yy * bb * (1 - d) + yy * beta) / (1 - yy * bb * d);
			for (int k = 0; k < 6; k++) {
				double ud = Math.pow(Math.max(u, 1e-12), d);
				double gv = u - yy * (bb * ud + beta), dg = 1 - yy * bb * d * ud / Math.max(u, 1e-12);
				u = Math.max(u - gv / Math.max(dg, 0.05), 0);
			}
			c[i] = (float) Math.pow(u, 1.0 / this.contrast);
		}
		for (int i = 0; i < 3; i++) x[i] = Math.max(0f, this.gradeInInv[i][0] * c[0] + this.gradeInInv[i][1] * c[1] + this.gradeInInv[i][2] * c[2]);
		return x;
	}

	private static float luma(float r, float g, float b) {
		return 0.2126f * r + 0.7152f * g + 0.0722f * b;
	}

	private static float smooth(float e0, float e1, float x) {
		float t = Math.min(Math.max((x - e0) / (e1 - e0), 0f), 1f);
		return t * t * (3f - 2f * t);
	}

	private static float linearStep(float e0, float e1, float x) {
		return Math.min(Math.max((x - e0) / (e1 - e0), 0f), 1f);
	}

	private static void put4(ByteBuffer b, int at, float x, float y, float z, float w) {
		b.putFloat(at, x).putFloat(at + 4, y).putFloat(at + 8, z).putFloat(at + 12, w);
	}

	private static void putRows(ByteBuffer b, int at, float[][] m) {
		for (int r = 0; r < 3; r++) put4(b, at + 16 * r, m[r][0], m[r][1], m[r][2], 0f);
	}
}
