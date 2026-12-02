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

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import mcopt.metal.shade.Live;
import mcopt.metal.shade.ShadeFrame;
import mcopt.metal.shade.ShadeLook;
import mcopt.metal.shade.ShadeSky;
import org.joml.Matrix4f;

public final class CloudParams {
	public static final int SIZE = 544;
	static final float OCTAVE_WEIGHT = CloudConfig.floatProperty("mcopt.shade.clouds.octaveWeight", 0.68f),
		OCTAVE_EXTINCTION = CloudConfig.floatProperty("mcopt.shade.clouds.octaveExtinction", 0.48f),
		SKY_EXTINCTION = CloudConfig.floatProperty("mcopt.shade.clouds.skyExtinction", 0.2f),
		SUNSET_FILL = CloudConfig.floatProperty("mcopt.shade.clouds.sunsetFill", 0.4f),
		AP_SUNSET = CloudConfig.floatProperty("mcopt.shade.clouds.apSunset", 1.5f),
		LIGHT_STEP = CloudConfig.floatProperty("mcopt.shade.clouds.lightStep", 4f),
		OD_STEP = CloudConfig.floatProperty("mcopt.shade.clouds.odStep", 2.5f),
		OD_MIN = CloudConfig.floatProperty("mcopt.shade.clouds.odMin", 0.5f);
	static final double WEATHER_PERIOD = 16384.0, NOISE_PERIOD = 120.0 * 64.0;
	static final float CURVATURE_RADIUS = 40000f;
	static final float SEA = 63f;
	static final float CIRRUS_AXIS = 0.52f;

	public int histW = 1, histH = 1, marchW = 1, marchH = 1, frame;
	public int checker = 3;
	public boolean reset = true, domeValid;
	public int domeUpdates;
	public boolean shadowUpdate = true;
	public float base = 200f, top = 350f;
	public double windX, windZ, wind3X, wind3Z, cirrusX, cirrusZ;
	public boolean vanillaCells;
	public double vanillaX, vanillaPeriodX = 3072.0, vanillaPeriodZ = 3072.0;
	public float vanillaStepX;
	public float windStepX, windStepZ;
	public float cellScale = 1f, billowScale = 1f;
	public float opacity = 1f;
	public int dev;
	public int mode;

	public final float[] light = new float[3];
	public final float[] lightDir = new float[3];
	public float shadowStrength;
	public boolean sunLit;

	private final Matrix4f m = new Matrix4f(), inv = new Matrix4f();
	private final float[] t = new float[3], tint = new float[3];
	private float sunFade = 1f;
	private float prevProjM11 = Float.NaN;

	public void pack(ByteBuffer out, ShadeFrame f, CloudWeather w) {
		ByteBuffer b = out.duplicate().order(ByteOrder.LITTLE_ENDIAN);
		this.cellScale = ShadeClouds.blocky() ? 1f : CloudConfig.cellScale();
		this.billowScale = ShadeClouds.blocky() ? 1f : CloudConfig.billowScale();
		m.translation(-f.jitterX, -f.jitterY, 0f).mul(f.viewProj).invert(inv);
		inv.get(0, b);
		m.translation(-f.prevJitterX, -f.prevJitterY, 0f).mul(f.prevViewProj).get(64, b);
		put4(b, 128, this.histW, this.histH, this.marchW, this.marchH);
		int n = Math.max(1, Math.min(4, this.checker));
		int slot = Math.floorMod(this.frame, n * n);
		int[] order = n == 4 ? ORDER4 : n == 3 ? ORDER3 : n == 2 ? ORDER2 : ORDER1;
		int cell = order[slot];
		float curM11 = Math.abs(f.proj.m11());
		boolean zooming = !Float.isNaN(this.prevProjM11) && curM11 > this.prevProjM11 * 1.001f;
		this.prevProjM11 = curM11;
		float maxAge = CloudConfig.maxAge(n);
		put4(b, 144, cell % n, cell / n, this.reset ? 1f : 0f, zooming ? maxAge : -maxAge);
		float camY = (float) f.cameraY;
		put4(b, 160, this.base, this.top, camY, 1f / (2f * CURVATURE_RADIUS));
		float storm = w.storm;
		float sigma = 0.15f * CloudConfig.density() * CloudConfig.sigmaScale() * (1f + 0.6f * storm);
		put4(b, 176, w.coverage, w.type, sigma, 0.78f);
		if (this.vanillaCells) {
			put4(b, 192, (float) wrap(f.cameraX + this.vanillaX, this.vanillaPeriodX), (float) wrap(f.cameraZ + 3.96, this.vanillaPeriodZ),
				(float) wrap(f.cameraX + this.wind3X, NOISE_PERIOD), (float) wrap(f.cameraZ + this.wind3Z, NOISE_PERIOD));
			put4(b, 208, this.vanillaStepX, 0f, 0f, storm);
		} else {
			double wp = WEATHER_PERIOD / this.cellScale, np = NOISE_PERIOD / this.billowScale;
			put4(b, 192, (float) wrap(f.cameraX + this.windX, wp), (float) wrap(f.cameraZ + this.windZ, wp),
				(float) wrap(f.cameraX + this.wind3X, np), (float) wrap(f.cameraZ + this.wind3Z, np));
			put4(b, 208, this.windStepX, this.windStepZ, CloudConfig.cirrus() ? w.cirrus * CloudConfig.userCirrus() : 0f, storm);
		}

		float sunY = f.sunDir.y;
		float mid = this.base + 0.4f * (this.top - this.base);
		this.sunLit = sunY > -0.1f;
		if (this.sunLit) {
			ShadeSky.transmittanceAbove(Math.max(mid - SEA, 0f) * CloudConfig.altitudeScale() / 1000f, Math.max(sunY, 0.01f), f.mie, t);
			float k = ShadeSky.SUN_INTENSITY * smoothstep(-0.1f, 0.0f, sunY) * (1f - 0.55f * f.rain) * (1f - 0.5f * f.thunder);
			float kc = mcopt.metal.shade.Look2.k("clouds");
			this.sunFade = 1f;
			if (kc > 0f) {
				float end = mcopt.metal.shade.Look2.v("cloudSunEnd", -0.035f, -0.1f, 0.05f);
				this.sunFade = 1f + (smoothstep(end, end + mcopt.metal.shade.Look2.v("cloudSunRamp", 0.06f, 0.01f, 0.2f), sunY) - 1f) * Math.min(kc, 1f);
				k *= this.sunFade;
			}
			float kt = mcopt.metal.shade.Look2.k("sunTint");
			if (kt > 0f) mcopt.metal.shade.Look2.sunTint(sunY, kt * (1f - f.rain) * mcopt.metal.shade.Look2.v("cloudTint", 0.2f, 0f, 1.5f), this.tint);
			for (int i = 0; i < 3; i++) this.light[i] = t[i] * k * (kt > 0f ? this.tint[i] : 1f);
			if (kc > 0f) {
				float bell = smoothstep(-0.06f, 0.0f, sunY) * (1f - smoothstep(0.08f, 0.25f, sunY));
				mcopt.metal.shade.Look2.chroma(this.light, 1f + (mcopt.metal.shade.Look2.v("cloudGold", 1.9f, 1f, 3f) - 1f) * bell * Math.min(kc, 1f) * (1f - f.rain));
			}
			this.lightDir[0] = f.sunDir.x;
			this.lightDir[1] = f.sunDir.y;
			this.lightDir[2] = f.sunDir.z;
		} else {
			for (int i = 0; i < 3; i++) this.light[i] = f.sky.light[i] * (float) Math.PI * 2f;
			this.lightDir[0] = f.moonDir.x;
			this.lightDir[1] = f.moonDir.y;
			this.lightDir[2] = f.moonDir.z;
		}
		float bright = CloudConfig.userBrightness();
		put4(b, 224, this.light[0] * bright, this.light[1] * bright, this.light[2] * bright, this.sunLit ? 1f : 0f);
		put4(b, 240, this.lightDir[0], this.lightDir[1], this.lightDir[2], this.dev);
		float[] as = f.sky.ambientSky, ag = f.sky.ambientGround;
		float albedo = 0.96f - 0.3f * storm;
		float sunsetFill = Live.f("mcopt.shade.clouds.sunsetFill", SUNSET_FILL);
		float fill = this.sunLit ? sunsetFill + (1f - sunsetFill) * smoothstep(0.04f, 0.35f, sunY) : 1f;
		float kcl = Math.min(mcopt.metal.shade.Look2.k("clouds"), 1f);
		float amb = 1f + (mcopt.metal.shade.Look2.v("cloudAmb", 0.75f, 0.2f, 1.5f) - 1f) * kcl * (this.sunLit ? smoothstep(0.02f, 0.2f, sunY) : 0f);
		if (this.sunLit) fill += (1f - fill) * (1f - this.sunFade);
		float[] sg = mcopt.metal.shade.Look2.SKY_GAIN;
		float bh = mcopt.metal.shade.Look2.blueHour;
		float bhk = 1f + (mcopt.metal.shade.Look2.v("cloudBlueAmb", 2.4f, 0.5f, 6f) - 1f) * bh * kcl;
		float sg0 = 1f + (sg[0] - 1f) * bh, sg1 = 1f + (sg[1] - 1f) * bh, sg2 = 1f + (sg[2] - 1f) * bh;
		put4(b, 256, as[0] * fill * bright * amb * sg0 * bhk, as[1] * fill * bright * amb * sg1 * bhk, as[2] * fill * bright * amb * sg2 * bhk, albedo);
		put4(b, 272, ag[0] * bright, ag[1] * bright, ag[2] * bright, 0.9f * amb);
		float lowSun = this.sunLit ? 1f - smoothstep(0.03f, 0.3f, sunY) : 0f;
		float ap = 9000f * (1f - 0.65f * f.rain) * (1f + CloudConfig.floatProperty("mcopt.shade.clouds.apSunset", AP_SUNSET) * lowSun);
		put4(b, 288, CloudConfig.steps(), CloudConfig.lightSteps(), 12000f, ap);
		double ca = Math.cos(CIRRUS_AXIS), sa = Math.sin(CIRRUS_AXIS);
		double cx = f.cameraX + this.cirrusX, cz = f.cameraZ + this.cirrusZ;
		this.cirrusAbove = CloudConfig.cirrusAbove();
		put4(b, 304, this.base + this.cirrusAbove, 0.45f, (float) wrap(cx * ca + cz * sa, WEATHER_PERIOD), (float) wrap(-cx * sa + cz * ca, WEATHER_PERIOD));
		float extent = CloudConfig.SHADOW_EXTENT;
		if (this.shadowUpdate || this.reset || !this.shadowValid) {
			float[] sl = f.sky.lightDir;
			float ly = Math.max(sl[1], 0.05f);
			float yRef = this.base + 0.35f * (this.top - this.base);
			double texel = extent / 256.0;
			double ccx = f.cameraX + sl[0] / ly * (yRef - camY), ccz = f.cameraZ + sl[2] / ly * (yRef - camY);
			this.shadowOriginX = Math.floor(ccx / texel) * texel;
			this.shadowOriginZ = Math.floor(ccz / texel) * texel;
			this.shadowRefY = yRef;
			this.shadowDir[0] = sl[0];
			this.shadowDir[1] = ly;
			this.shadowDir[2] = sl[2];
			this.shadowValid = true;
		}
		float[] sl = this.shadowDir;
		float ly = sl[1];
		float yRef = this.shadowRefY;
		float relX = (float) (this.shadowOriginX - f.cameraX), relZ = (float) (this.shadowOriginZ - f.cameraZ);
		put4(b, 320, extent, yRef, relX, relZ);
		put4(b, 336, 0.8f, 0.12f, 0.8f, this.opacity);
		put4(b, 352, this.domeUpdates & 0xffff, Math.min(Math.max(CloudConfig.floatProperty("mcopt.shade.clouds.baseSpread", 0.25f), 0f), 0.6f),
			0.4f, CloudConfig.domeSteps());
		put4(b, 368, this.frame & 0xffff, LIGHT_STEP, SEA - 6f, CloudConfig.detail());
		float fovY = (float) (2.0 * Math.atan(1.0 / Math.max(Math.abs(f.proj.m11()), 1e-3f)));
		put4(b, 384, (float) Math.cos(CIRRUS_AXIS), (float) Math.sin(CIRRUS_AXIS), n, fovY / Math.max(this.histH, 1) * Math.min(n, 3));
		put4(b, 400, sl[0], ly, sl[2], this.mode);
		float low = this.sunLit ? 1f - smoothstep(0.03f, 0.3f, sunY) : 0f;
		put4(b, 416, (OCTAVE_WEIGHT - 0.15f * low) * (1f + (mcopt.metal.shade.Look2.v("cloudOctave", 0.9f, 0.3f, 1.5f) - 1f) * kcl * (this.sunLit ? smoothstep(0.0f, 0.1f, sunY) : 0f)), OCTAVE_EXTINCTION, SKY_EXTINCTION, ShadeClouds.blocky() ? (this.vanillaCells ? 2f : 1f) : 0f);
		float shear = ShadeClouds.blocky() ? 0f : 25f + 3f * w.windSpeed;
		put4(b, 432, w.windX * shear, w.windZ * shear, OD_STEP, OD_MIN);
		put4(b, 448, this.cellScale, this.billowScale, ShadeClouds.blocky() ? 1f : CloudConfig.edge(), CloudConfig.photonLight());
		float altoDay = CloudConfig.altoDay();
		float alto = ShadeClouds.blocky() || this.vanillaCells ? 0f : (altoDay >= 0f ? altoDay : w.alto) * CloudConfig.alto();
		put4(b, 464, alto, this.top + CloudConfig.altoAbove(), CloudConfig.altoThickness(), CloudConfig.altoSigma() * CloudConfig.density());
		float farStart = Live.f("mcopt.shade.clouds.farStart", 1200f, 100f, 20000f);
		put4(b, 480, farStart, Math.max(farStart + 100f, Live.f("mcopt.shade.clouds.farEnd", 4000f, 200f, 30000f)), 1f / CloudConfig.sigmaScale(),
			CloudConfig.dtMax());
		put4(b, 496, Math.round(CloudConfig.altoCells() * 4f) / 4f, CloudConfig.altoSoft(), CloudConfig.altoRows(), CloudConfig.altoCover());
		put4(b, 512, CloudConfig.horizonAp(), Live.f("mcopt.shade.clouds.horizonTop", 0.08f, 0.01f, 0.5f), ShadeClouds.blocky() ? 0f : CloudConfig.farLightMip(),
			CloudConfig.farLightGain());
		float kd = ShadeClouds.blocky() ? 0f : Math.min(mcopt.metal.shade.Look2.k("clouds"), 1f);
		put4(b, 528, 1f + (mcopt.metal.shade.Look2.v("cloudDetailFreq", 1.4f, 0.5f, 3f) - 1f) * kd, mcopt.metal.shade.Look2.v("cloudCurl", 9f, 0f, 40f) * kd,
			6.2831853f / mcopt.metal.shade.Look2.v("cloudCurlSize", 55f, 10f, 400f), 1f + (mcopt.metal.shade.Look2.v("cloudDetailMip", 0.5f, 0f, 2f) - 1f) * kd);
		this.shadowStrength = CloudConfig.shadows() ? CloudConfig.shadowStrength() * smoothstep(0.04f, 0.18f, f.sky.lightDir[1]) * this.opacity : 0f;

		this.shadowExtent = extent;
		this.shadowRelX = relX;
		this.shadowRelZ = relZ;
		this.shadowLx = sl[0] / ly;
		this.shadowLz = sl[2] / ly;
		this.cameraY = camY;
	}

	private float shadowExtent = 1f, shadowRefY, shadowRelX, shadowRelZ, shadowLx, shadowLz, cameraY;
	private float cirrusAbove = CloudConfig.CIRRUS_ABOVE;
	private double shadowOriginX, shadowOriginZ;
	private final float[] shadowDir = new float[3];
	private boolean shadowValid;

	public void packLook(ByteBuffer look, boolean active) {
		ByteBuffer b = look.duplicate().order(ByteOrder.LITTLE_ENDIAN);
		int bits = b.getInt(ShadeLook.TIER + 4);
		b.putInt(ShadeLook.TIER + 4, active ? bits | FEATURE_CLOUDS : bits & ~FEATURE_CLOUDS);
		if (!active) {
			put4(b, ShadeLook.CLOUDS0, 0f, 0f, 0f, 0f);
			put4(b, ShadeLook.CLOUDS1, 0f, 0f, CloudConfig.aerialSun() ? CloudConfig.DEV_AP_SUN : 0f, 0f);
			return;
		}
		float e = this.shadowExtent;
		float u0 = (this.shadowLx * (this.shadowRefY - this.cameraY) - this.shadowRelX) / e + 0.5f;
		float v0 = (this.shadowLz * (this.shadowRefY - this.cameraY) - this.shadowRelZ) / e + 0.5f;
		int o = ShadeLook.CLOUD_SHADOW_VP;
		float invE = 1f / e;
		put4(b, o, invE, 0f, 0f, 0f);
		put4(b, o + 16, -this.shadowLx * invE, -this.shadowLz * invE, 0f, 0f);
		put4(b, o + 32, 0f, invE, 0f, 0f);
		put4(b, o + 48, u0, v0, 0f, 1f);
		boolean shadowUse = (this.dev & CloudConfig.DEV_NO_SHADOW_USE) == 0;
		put4(b, ShadeLook.CLOUDS0, this.base - this.cameraY, this.top - this.cameraY, shadowUse ? this.shadowStrength : 0f, 1f);
		put4(b, ShadeLook.CLOUDS1, this.domeValid ? 1f : 0f, this.base + this.cirrusAbove - this.cameraY,
			this.dev | (CloudConfig.lateFog() ? 0 : CloudConfig.DEV_EARLY_FOG) | (CloudConfig.aerialSun() ? CloudConfig.DEV_AP_SUN : 0), CloudConfig.smooth() ? 1f : 0f);
	}

	private static final int[] ORDER1 = {0}, ORDER2 = {0, 3, 1, 2}, ORDER3 = {0, 7, 5, 2, 6, 4, 8, 3, 1};
	private static final int[] ORDER4 = {0, 10, 2, 8, 5, 15, 7, 13, 1, 11, 3, 9, 4, 14, 6, 12};

	public static final int FEATURE_CLOUDS = 4096;

	static double wrap(double v, double period) {
		double r = v % period;
		return r < 0 ? r + period : r;
	}

	private static void put4(ByteBuffer b, int at, float x, float y, float z, float w) {
		b.putFloat(at, x).putFloat(at + 4, y).putFloat(at + 8, z).putFloat(at + 12, w);
	}

	static float smoothstep(float e0, float e1, float x) {
		float v = Math.max(0f, Math.min(1f, (x - e0) / (e1 - e0)));
		return v * v * (3f - 2f * v);
	}
}
