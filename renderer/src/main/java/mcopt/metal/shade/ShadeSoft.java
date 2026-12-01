// Russet's own: the Soft style's colours, ported from Mellow (https://modrinth.com/shader/mellow, Copyright (c) 2026 TheCMK, MIT
// License, LICENSES/MIT-Mellow.txt): its time-of-day weights (shaders.properties), its default colour scheme and how it mixes it
// (light_colors.glsl, light_colors.vsh), its ambient and least light (lighting.glsl, colors.glsl), its fog's amount, its Nether
// and End (sky.glsl, fog.glsl) and its display transform (final.fsh, for colours the CPU works out).
package mcopt.metal.shade;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.state.level.SkyRenderState;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.dimension.DimensionType;
import org.joml.Matrix3f;
import org.joml.Vector3f;
import org.joml.Vector4f;
import org.jspecify.annotations.Nullable;

public final class ShadeSoft {
	static final float EXPOSURE = 1.7f;
	private static final float[] SKY_T_NOON = lin(0.17f, 0.35f, 0.7f), SKY_T_SUNRISE = lin(0f, 0.3f, 0.5f), SKY_T_SUNSET = lin(0f, 0.15f, 0.25f),
		SKY_T_NIGHT = lin(0f, 0.025f, 0.075f);
	private static final float[] SKY_G_NOON = lin(0.5f, 0.55f, 0.6f), SKY_G_SUNRISE = lin(0.5f, 0.4f, 0.38f), SKY_G_SUNSET = lin(0.3f, 0.25f, 0.25f),
		SKY_G_NIGHT = lin(0.15f, 0.2f, 0.25f);
	private static final float[] SUN_NOON = lin(1.2f, 1.1f, 1.0f), SUN_SUNRISE = lin(0.8f, 0.6f, 0.4f), SUN_SUNSET = lin(0.8f, 0.5f, 0.2f),
		MOON = lin(0.4f, 0.4f, 0.5f);
	private static final float[] SUN_GLARE = lin(0.8f, 0.45f, 0f), FOG_GLARE = lin(0.7f, 0.45f, 0f);
	private static final float[] WATER = lin(0f, 0.35f, 0.25f);
	static final float[] TORCH = lin(1f, 0.75f, 0.5f);
	private static final float AMBIENT_SUNRISE = 0.4f, AMBIENT_NOON = 0.55f, AMBIENT_SUNSET = 0.45f, AMBIENT_NIGHT = 0.2f;
	private static final float[] NETHER_AMBIENT = lin(0.48f, 0.24f, 0.18f), END_AMBIENT = lin(0.2f, 0.17f, 0.25f), END_DIRECT = lin(0.3f, 0.23f, 0.45f),
		END_SKY = lin(0.15f, 0.1f, 0.2f), END_GLOW1 = lin(0f, 0.45f, 0.25f), END_GLOW2 = lin(0.45f, 0.3f, 0.1f);
	private static final float NETHER_ABOVE = 0.6f, NETHER_HAZE_MAX = 0.45f, END_SLANT = 1.2f;
	private static final float[] NETHER_BELOW = lin(0.7f, 0.33f, 0.12f), NETHER_HAZE = lin(0.55f, 0.2f, 0.06f);
	private static final float[] STORM_HAZE = {0.028f, 0.049f, 0.074f}, STORM_TOP = {0.012f, 0.022f, 0.036f}, STORM_EYE = {0.22f, 0.45f, 0.7f},
		STORM_AMBIENT = {0.05f, 0.065f, 0.085f}, STORM_LIGHT = {0.09f, 0.12f, 0.15f};
	private static final float STORM_HAZE_DIST = 260f;
	private static final float GLOW_MEAN = 0.37f;
	public static final boolean DIMS = ShadeConfig.SOFT_DIMS;

	public static boolean endShadows() {
		return !"false".equals(System.getProperty("mcopt.shade.soft.endShadows"));
	}

	private static boolean on;
	private static final float[] top = new float[3], ground = new float[3], glare = new float[3], direct = new float[3], fogSun = new float[3];
	private static float fogAmount, twilight, night, day, ambient, outdoors = -1f, height = Float.NaN, darkBelow, darkReach, border;
	private static float @Nullable [] far;
	private static final float[] FAR = new float[45], WATER_TINT = new float[4], up = new float[3], down = new float[3], side = new float[3], side2 = new float[3];
	private static final float[] NETHER_SKY = lin(0.2f, 0.05f, 0.04f), glow1 = new float[3], glow2 = new float[3];
	private static int dimension;
	private static float flashX, flashZ, flash, haze;
	private static float storm;
	private static final float[] UP = {0f, 1f, 0f};

	private ShadeSoft() {
	}

	public static boolean on() {
		return on;
	}

	static void update(ShadeFrame f, SkyRenderState skyState, int moonPhase, float dt, boolean snap) {
		dimension = f.dimension;
		on = f.dimension == ShadeFrame.DIM_OVERWORLD || DIMS && (f.dimension == ShadeFrame.DIM_NETHER || f.dimension == ShadeFrame.DIM_END);
		f.soft = on;
		far = null;
		if (!on || f.dimension != ShadeFrame.DIM_OVERWORLD) {
			outdoors = -1f;
			if (on) dims(f, skyState);
			return;
		}
		float rain = f.rain, thunder = f.thunder;
		float wt = f.worldTime;
		float s = Math.min(Math.abs((float) Math.sin(wt / 24000.0 * 2 * Math.PI)) * 2f, 1f);
		boolean pm = wt >= 12000f;
		night = pm ? s : 0f;
		day = pm ? 0f : s;
		float sunset = (1f - night - day) * ((int) (wt / 8000f) % 2 == 1 ? 1f : 0f);
		float sunrise = sunset > 0f ? 0f : 1f - night - day;
		twilight = sunrise + sunset;
		float[] sky = lin(f.skyColor[0], f.skyColor[1], f.skyColor[2]);
		for (int i = 0; i < 3; i++) {
			top[i] = SKY_T_SUNRISE[i] * sunrise + SKY_T_NOON[i] * day + SKY_T_SUNSET[i] * sunset + SKY_T_NIGHT[i] * night;
			ground[i] = SKY_G_SUNRISE[i] * sunrise + SKY_G_NOON[i] * day + SKY_G_SUNSET[i] * sunset + SKY_G_NIGHT[i] * night;
		}
		float l1 = luma(top);
		for (int i = 0; i < 3; i++) top[i] += (sky[i] - top[i]) * 0.3f;
		float mixed = luma(top) + 1e-9f;
		for (int i = 0; i < 3; i++) top[i] *= l1 / mixed;
		saturate(top, (1f - rain * 0.5f) * (1f - thunder * 0.66f));
		float darken = (1f - rain * 0.33f) * (1f - thunder * 0.5f);
		for (int i = 0; i < 3; i++) {
			top[i] *= darken;
			ground[i] *= darken;
		}
		ambient = lin1(AMBIENT_SUNRISE * sunrise + AMBIENT_NOON * day + AMBIENT_SUNSET * sunset + (AMBIENT_NIGHT + f.nightVision / 4f) * night);
		float h = (float) Math.cos(f.dayTime * 2 * Math.PI);
		if (h > 0f) {
			for (int i = 0; i < 3; i++) direct[i] = SUN_SUNRISE[i] * sunrise + SUN_NOON[i] * day + SUN_SUNSET[i] * sunset;
		} else {
			float phase = (float) Math.cos(Math.floorMod(moonPhase, 8) / 8.0 * 2 * Math.PI) * 0.15f + 0.85f;
			for (int i = 0; i < 3; i++) direct[i] = MOON[i] * phase;
		}
		float fade = smoothstep(0f, 0.2f, Math.abs(h));
		for (int i = 0; i < 3; i++) direct[i] *= fade;
		saturate(direct, (1f - rain * 0.5f) * (1f - thunder * 0.5f));
		float dim = (1f - rain * 0.5f) * (1f - thunder * 0.75f);
		for (int i = 0; i < 3; i++) direct[i] *= dim;
		float g = (1f - rain * 0.33f) * (1f - thunder * 0.75f) * twilight * twilight;
		for (int i = 0; i < 3; i++) glare[i] = SUN_GLARE[i] * g;
		float fg = twilight * (1f - 0.33f * (rain + thunder)) * 4f;
		for (int i = 0; i < 3; i++) fogSun[i] = direct[i] * day + FOG_GLARE[i] * fg;
		float out = f.eyeSkyLight > 3 ? 1f : 0f;
		double y = f.cameraY;
		if (snap || outdoors < 0f || Float.isNaN(height)) {
			outdoors = out;
			height = (float) y;
		} else {
			outdoors += (out - outdoors) * (1f - (float) Math.pow(2, -dt / 10f));
			height += ((float) y - height) * (1f - (float) Math.pow(2, -dt / 20f));
		}
		fogAmount = (sunrise + night + 1f + rain) * outdoors;
		darkBelow = (1f - outdoors) * (1f - smoothstep(45f, 55f, (float) y));
		darkReach = Math.min(Math.max(height * 0.02f, 1e-8f), 0.7f);
		border = f.fogRenderStart < f.fogRenderEnd && f.fogRenderEnd < 1e5f ? f.fogRenderEnd : -1e6f;

		for (int i = 0; i < 3; i++) f.sky.light[i] = direct[i] * 1.2f;
		ambientFacing(f, 0f, 1f, 0f, f.sky.ambientSky);
		ambientFacing(f, 0f, -1f, 0f, f.sky.ambientGround);
		float ax = f.sunDir.x, az = f.sunDir.z, al = (float) Math.sqrt(ax * ax + az * az);
		if (al < 1e-4f) {
			ax = 1f;
			az = 0f;
			al = 1f;
		}
		ambientFacing(f, ax / al, 0f, az / al, f.sky.ambientToward);
		ambientFacing(f, -ax / al, 0f, -az / al, f.sky.ambientAway);
		skyToward(f, 0f, 1f, 0f, f.sky.zenith);
		for (int i = 0; i < 8; i++) {
			float x = i / 3.5f - 1f;
			skyToward(f, x, 0f, (float) Math.sqrt(Math.max(1f - x * x, 0f)), f.sky.horizon[i]);
		}
		f.minAmbient = lin1(Math.min(Math.max(0.15f + f.brightness * 0.1f - 0.1f, 0f), 0.5f)) + f.nightVision / 7f;
		f.exposure = exposure();
		if (f.fogColor[3] < 0.5f && border > 0f) farLight(f);
	}

	private static void dims(ShadeFrame f, SkyRenderState skyState) {
		boolean nether = f.dimension == ShadeFrame.DIM_NETHER;
		float[] amb = nether ? NETHER_AMBIENT : END_AMBIENT;
		float below = nether ? Math.max(mcopt.metal.shade.vl.VlConfig.live("mcopt.shade.soft.netherGlow", 1f), 0f) : 0f;
		haze = nether ? NETHER_HAZE_MAX * Math.max(mcopt.metal.shade.vl.VlConfig.live("mcopt.shade.soft.netherHaze", 1f), 0f) : 0f;
		storm = nether ? 0f : Math.max(mcopt.metal.shade.vl.VlConfig.live("mcopt.shade.soft.endStorm", 1f), 0f);
		boolean st = storm > 0f;
		for (int i = 0; i < 3; i++) {
			top[i] = nether ? NETHER_SKY[i] : st ? STORM_TOP[i] : END_SKY[i];
			ground[i] = nether ? amb[i] * Math.max(1f + (NETHER_ABOVE - 1f) * below, 0f) : st ? STORM_AMBIENT[i] : amb[i];
			direct[i] = nether ? 0f : (st ? STORM_LIGHT[i] : END_DIRECT[i]) * END_SLANT;
			glow1[i] = nether ? Math.max(amb[i] + (NETHER_BELOW[i] - amb[i]) * below, 0f) : st ? STORM_HAZE[i] : END_GLOW1[i];
			glow2[i] = nether ? NETHER_HAZE[i] : st ? STORM_EYE[i] : END_GLOW2[i];
		}
		float end = f.fogRenderStart < f.fogRenderEnd && f.fogRenderEnd < 1e5f ? f.fogRenderEnd : -1e6f;
		border = nether && end > 0f ? Math.min(end, f.fogEnvEnd + 16f) : end;
		flash = nether ? 0f : Math.max(skyState.endFlashIntensity, 0f);
		if (flash > 1e-4f) {
			Vector3f d = new Matrix3f().rotateY((float) Math.toRadians(180f - skyState.endFlashYAngle))
				.rotateX((float) Math.toRadians(-90f - skyState.endFlashXAngle)).transform(new Vector3f(0f, 1f, 0f)).normalize();
			flashX = d.x;
			flashZ = d.z;
		}
		if (st) for (int i = 0; i < 3; i++) glow2[i] *= 1f + 4f * flash;
		for (int i = 0; i < 3; i++) {
			f.sky.light[i] = direct[i];
			f.sky.ambientSky[i] = f.sky.ambientGround[i] = f.sky.ambientToward[i] = f.sky.ambientAway[i] = nether ? amb[i] : ground[i];
		}
		f.sky.sunLight = !nether;
		float[] l = nether ? UP : mcopt.metal.shade.dims.ShadeDims.endLight();
		System.arraycopy(l, 0, f.sky.lightDir, 0, 3);
		dimsSky(nether, 1f, f.sky.zenith);
		for (int i = 0; i < 8; i++) dimsSky(nether, 0f, f.sky.horizon[i]);
		f.minAmbient = lin1(Math.min(Math.max(0.15f + f.brightness * 0.1f - 0.1f, 0f), 0.5f)) + f.nightVision / 7f;
		f.exposure = exposure();
		if (f.fogType == ShadeFrame.FOG_AIR && !closedIn()) f.fogColor[3] = 0f;
		if (!nether && f.fogColor[3] < 0.5f && border > 0f) farEnd(f);
	}

	private static void farEnd(ShadeFrame f) {
		float e = f.exposure;
		float slant = f.sky.lightDir[1], sides = (Math.abs(f.sky.lightDir[0]) + Math.abs(f.sky.lightDir[2])) * 0.25f;
		for (int i = 0; i < 3; i++) {
			up[i] = ground[i] + direct[i] * slant;
			side[i] = ground[i] + direct[i] * sides;
		}
		float lu = Math.max(luma(up), 1e-6f);
		for (int i = 0; i < 3; i++) FAR[i] = (float) Math.pow(up[i] * e, 1 / 2.2);
		FAR[3] = 1f;
		FAR[4] = FAR[5] = FAR[6] = (float) Math.pow(luma(side) / lu, 1 / 2.2);
		java.util.Arrays.fill(FAR, 7, FAR.length, 0f);
		dimsSky(false, 1f, side);
		dimsSky(false, 0f, side2);
		for (int i = 0; i < 3; i++) {
			FAR[7 + i] = side[i];
			FAR[11 + i] = Math.max((side2[i] - 0.25f * side[i]) / 0.75f, 0f);
		}
		FAR[14] = e;
		FAR[18] = storm > 0f ? STORM_HAZE_DIST : 0f;
		FAR[26] = border;
		FAR[28] = 1f;
		FAR[30] = (float) f.cameraY;
		far = FAR;
	}

	private static void dimsSky(boolean nether, float y, float[] out) {
		for (int i = 0; i < 3; i++) out[i] = top[i];
		if (nether) return;
		if (storm > 0f) {
			float k = (float) Math.sqrt(Math.max(y, 0f)), dark = 1f - 0.6f * smoothstep(0f, 0.5f, -y);
			for (int i = 0; i < 3; i++) out[i] = (glow1[i] + (top[i] - glow1[i]) * k) * dark;
			return;
		}
		float glow = GLOW_MEAN * (1f - Math.abs(y)) * fogify(y + 0.2f, 0.05f), voidK = 1f - fogify(Math.max(y + 0.2f, 0f), 0.02f);
		for (int i = 0; i < 3; i++) out[i] = (top[i] + (glow1[i] + glow2[i]) * glow) * voidK;
	}

	private static boolean closedIn() {
		Player p = Minecraft.getInstance().player;
		return p != null && (p.hasEffect(MobEffects.BLINDNESS) || p.hasEffect(MobEffects.DARKNESS));
	}

	private static float exposure() {
		return EXPOSURE * (float) Math.pow(2, ShadeSettings.ev());
	}

	public static void netherSky(@Nullable ClientLevel level, Vector4f dest) {
		if (!DIMS || level == null || !Shade.on() || !ShadeBindings.ready() || ShadeBindings.fallback() || closedIn()) return;
		DimensionType.Skybox box = level.dimensionType().skybox();
		if (box == DimensionType.Skybox.OVERWORLD || box == DimensionType.Skybox.END) return;
		float[] c = lin(Math.max(dest.x, 0f), Math.max(dest.y, 0f), Math.max(dest.z, 0f));
		float len = (float) Math.sqrt(c[0] * c[0] + c[1] * c[1] + c[2] * c[2]) + 1e-6f;
		for (int i = 0; i < 3; i++) NETHER_SKY[i] = (c[i] * 0.6f + c[i] / len * 0.4f) / 3f;
		float[] out = new float[3];
		output(NETHER_SKY, exposure(), out);
		dest.set(out[0], out[1], out[2], dest.w);
	}

	static void output(float[] radiance, float exposure, float[] out) {
		for (int i = 0; i < 3; i++) out[i] = (float) Math.pow(clamp01(uchimura(Math.max(radiance[i], 0f) * exposure)), 1 / 2.2);
		if (ShadeConfig.HDR && ShadePost.active()) return;
		float mn = Math.min(out[0], Math.min(out[1], out[2])), mx = Math.max(out[0], Math.max(out[1], out[2])), mid = (mn + mx) * 0.5f;
		float sat = (1f - clamp01(mx - mn)) * clamp01(1f - mx) * luma(out) * 5f;
		for (int i = 0; i < 3; i++) out[i] = clamp01(out[i] + (mid + (out[i] - mid) * 1.2f - out[i]) * sat);
	}

	static float[] ldrToHdr(float r, float g, float b) {
		float[] s = {r, g, b};
		for (int i = 0; i < 3; i++) s[i] = uchimuraInverse(Math.min((float) Math.pow(clamp01(s[i]), 2.2), 0.98f));
		return s;
	}

	private static float uchimura(float x) {
		final float m = 0.22f, l0 = (1f - m) * 0.4f, s0 = m + l0, s1 = m + l0, cp = -1f / (1f - s1);
		float w0 = 1f - smoothstep(0f, m, x), w2 = x >= m + l0 ? 1f : 0f, w1 = 1f - w0 - w2;
		float t = m * (float) Math.pow(Math.max(x / m, 1e-9f), 1.33f), shoulder = 1f - (1f - s1) * (float) Math.exp(cp * (x - s0));
		return t * w0 + x * w1 + shoulder * w2;
	}

	private static float uchimuraInverse(float y) {
		if (y >= 0.532f) return 0.532f - (float) Math.log(Math.max((1f - y) / 0.468f, 1e-6f)) / 2.1367521f;
		if (y >= 0.22f) return y;
		float x = y;
		for (int i = 0; i < 4; i++) {
			float t = clamp01(x / 0.22f), w0 = 1f - t * t * (3f - 2f * t);
			float tt = 0.22f * (float) Math.pow(Math.max(t, 1e-6f), 1.33f), dt = 1.33f * (float) Math.pow(Math.max(t, 1e-6f), 0.33f);
			float d = 1f + (dt - 1f) * w0 - (tt - x) * (6f * t * (1f - t) / 0.22f);
			x = Math.min(Math.max(x - (x + (tt - x) * w0 - y) / Math.max(d, 0.05f), 0f), 0.22f);
		}
		return x;
	}

	public static float @Nullable [] far() {
		return Shade.on() ? far : null;
	}

	private static void farLight(ShadeFrame f) {
		float e = f.exposure;
		faceLight(f, 0f, 1f, 0f, up);
		faceLight(f, 0f, -1f, 0f, down);
		faceLight(f, 0f, 0f, 1f, side);
		faceLight(f, 0f, 0f, -1f, side2);
		for (int i = 0; i < 3; i++) side[i] = (side[i] + side2[i]) * 0.5f;
		float lu = Math.max(luma(up), 1e-6f), ns = luma(side);
		for (int i = 0; i < 3; i++) FAR[i] = (float) Math.pow(up[i] * e, 1 / 2.2);
		FAR[3] = 1f;
		FAR[4] = (float) Math.pow(luma(down) / lu, 1 / 2.2);
		FAR[5] = (float) Math.pow(ns / lu, 1 / 2.2);
		faceLight(f, 1f, 0f, 0f, side);
		faceLight(f, -1f, 0f, 0f, side2);
		for (int i = 0; i < 3; i++) side[i] = (side[i] + side2[i]) * 0.5f;
		FAR[6] = (float) Math.pow(luma(side) / lu, 1 / 2.2);
		float[][] v = {top, ground, glare, direct, fogSun};
		float[] w = {fogAmount, e, night, day, border};
		for (int k = 0; k < 5; k++) {
			for (int i = 0; i < 3; i++) FAR[7 + k * 4 + i] = v[k][i];
			FAR[7 + k * 4 + 3] = w[k];
		}
		FAR[27] = f.sunDir.x;
		FAR[28] = f.sunDir.y;
		FAR[29] = f.sunDir.z;
		FAR[30] = (float) f.cameraY;
		farWater(f);
		far = FAR;
	}

	private static void farWater(ShadeFrame f) {
		java.util.Arrays.fill(FAR, 31, FAR.length, 0f);
		if (!mcopt.metal.shade.water.ShadeWater.ON || !Live.b("mcopt.lod.shadeWater", true)) return;
		ShadeSettings.waterTint(WATER_TINT);
		waterTint(WATER_TINT);
		System.arraycopy(WATER_TINT, 0, FAR, 31, 4);
		for (int i = 0; i < 3; i++) FAR[35 + i] = f.sky.light[i] * f.exposure;
		FAR[38] = ShadeSettings.clarity() * RussetLook.WATER_CLARITY;
		System.arraycopy(f.sky.lightDir, 0, FAR, 39, 3);
		FAR[42] = ShadeSettings.reflect();
		FAR[43] = Live.f(ShadeLook.U + "glint", 1f, 0f, 3f);
		FAR[44] = f.rain;
	}

	private static void faceLight(ShadeFrame f, float x, float y, float z, float[] out) {
		ambientFacing(f, x, y, z, out);
		float[] l = f.sky.lightDir;
		float nl = Math.max(x * l[0] + y * l[1] + z * l[2], 0f);
		for (int i = 0; i < 3; i++) out[i] += f.sky.light[i] * nl;
	}

	private static void ambientFacing(ShadeFrame f, float x, float y, float z, float[] out) {
		float d = (x * f.sunDir.x + y * f.sunDir.y + z * f.sunDir.z) * 0.5f + 0.5f, up = y * 0.5f + 0.5f;
		for (int i = 0; i < 3; i++) {
			float g = ground[i] + glare[i] * d * d;
			out[i] = (ambient + (g + (top[i] - g) * up - ambient) * 0.4f) * 0.85f;
		}
	}

	private static void skyToward(ShadeFrame f, float x, float y, float z, float[] out) {
		float d = (x * f.sunDir.x + y * f.sunDir.y + z * f.sunDir.z) * 0.5f + 0.5f, up = Math.max(y + 0.1f, 0f), w = 0.03f / (up * up + 0.03f);
		for (int i = 0; i < 3; i++) out[i] = top[i] + (ground[i] + glare[i] * d * d - top[i]) * w;
	}

	static void waterTint(float[] tint) {
		if (tint[3] > 0f) return;
		tint[0] = WATER[0];
		tint[1] = WATER[1];
		tint[2] = WATER[2];
		tint[3] = 0.5f;
	}

	static void pack(ByteBuffer out) {
		ByteBuffer b = out.duplicate().order(ByteOrder.LITTLE_ENDIAN);
		if (!on) {
			for (int i = 0; i < 24; i++) b.putFloat(ShadeLook.SOFT0 + 4 * i, 0f);
			return;
		}
		if (dimension != ShadeFrame.DIM_OVERWORLD) {
			put4(b, ShadeLook.SOFT0, top, 0f);
			put4(b, ShadeLook.SOFT0 + 16, ground, 0f);
			put4(b, ShadeLook.SOFT0 + 32, glow1, flashX);
			put4(b, ShadeLook.SOFT0 + 48, direct, flashZ);
			put4(b, ShadeLook.SOFT0 + 64, glow2, flash);
			b.putFloat(ShadeLook.SOFT0 + 80, dimension == ShadeFrame.DIM_NETHER ? haze : storm).putFloat(ShadeLook.SOFT0 + 84, 1f)
				.putFloat(ShadeLook.SOFT0 + 88, storm > 0f ? STORM_HAZE_DIST : 0f).putFloat(ShadeLook.SOFT0 + 92, border);
			return;
		}
		put4(b, ShadeLook.SOFT0, top, fogAmount);
		put4(b, ShadeLook.SOFT0 + 16, ground, twilight);
		put4(b, ShadeLook.SOFT0 + 32, glare, night);
		put4(b, ShadeLook.SOFT0 + 48, direct, ambient);
		put4(b, ShadeLook.SOFT0 + 64, fogSun, day);
		b.putFloat(ShadeLook.SOFT0 + 80, darkBelow).putFloat(ShadeLook.SOFT0 + 84, darkReach).putFloat(ShadeLook.SOFT0 + 88, 0f).putFloat(ShadeLook.SOFT0 + 92, border);
	}

	private static void put4(ByteBuffer b, int at, float[] v, float w) {
		b.putFloat(at, v[0]).putFloat(at + 4, v[1]).putFloat(at + 8, v[2]).putFloat(at + 12, w);
	}

	static float lin1(float x) {
		return x * (x * (x * 0.305306011f + 0.682171111f) + 0.012522878f);
	}

	private static float[] lin(float r, float g, float b) {
		return new float[] {lin1(r), lin1(g), lin1(b)};
	}

	private static float luma(float[] c) {
		return c[0] * 0.299f + c[1] * 0.587f + c[2] * 0.114f;
	}

	private static void saturate(float[] c, float s) {
		float l = luma(c);
		for (int i = 0; i < 3; i++) c[i] = l + (c[i] - l) * s;
	}

	private static float clamp01(float x) {
		return Math.min(Math.max(x, 0f), 1f);
	}

	private static float fogify(float x, float w) {
		return w / (x * x + w);
	}

	private static float smoothstep(float a, float b, float x) {
		float t = Math.min(Math.max((x - a) / (b - a), 0f), 1f);
		return t * t * (3f - 2f * t);
	}
}
