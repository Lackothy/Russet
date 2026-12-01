// Russet's own: the Soft look (ShadeLook.tier.z 3; ShadeSoft.java works out its colours once a frame), ported from Mellow
// (https://modrinth.com/shader/mellow, Copyright (c) 2026 TheCMK, MIT License, LICENSES/MIT-Mellow.txt): its sky, its lighting
// with shadows on, its border and air fog and its stars, at its defaults, and its Nether and End; and Russet's own Nether light and
// End storm (shadeSoftStorm, after the look of Bliss's End: none of Bliss's code read). Loaded after shade_common.metal
// (ShadeMsl.prelude, ShadeMsl.lut). Radiance is linear and before exposure, as everywhere in the shaders.
#ifndef MCOPT_SHADE_SOFT
#define MCOPT_SHADE_SOFT

#define SHADE_SOFT_ISO 0.0795775f

static inline float shadeSoftPhase(float a, float g) {
	float g2 = g * g;
	return SHADE_SOFT_ISO * (1.5 * ((1.0 - g2) / (2.0 + g2)) * ((1.0 + a * a) / (1.0 + g2 - 2.0 * g * a)) + g * a);
}

static inline bool shadeSoftDims(constant ShadeFrame &f) { return f.flags.x == SHADE_DIM_NETHER || f.flags.x == SHADE_DIM_END; }

static inline float shadeSoftFogify(float x, float w) { return w / (x * x + w); }

static inline float shadeSoftCell(float2 c) { return fract(sin(dot(c, float2(12.9898, 78.233))) * 43758.5453); }
static inline float shadeSoftValue(float2 q) {
	float2 i = floor(q), u = q - i;
	u = u * u * (3.0 - 2.0 * u);
	return mix(mix(shadeSoftCell(i), shadeSoftCell(i + float2(1.0, 0.0)), u.x), mix(shadeSoftCell(i + float2(0.0, 1.0)), shadeSoftCell(i + 1.0), u.x), u.y);
}
static inline float shadeSoftNoise(float2 x) {
	return 0.494 + (0.8 * shadeSoftValue(x / 32.0) + 0.2 * shadeSoftValue(x / 8.0 + 17.0) - 0.5) * 0.72;
}

static inline float shadeSoftFbm(float2 x) {
	const float c = 0.87758256, s = 0.47942554;
	float v = 0.5 * shadeSoftNoise(x);
	return v + 0.25 * shadeSoftNoise(float2(c * x.x - s * x.y, s * x.x + c * x.y) * 2.0 + 100.0);
}

static float3 shadeSoftEndSky(float3 v, constant ShadeLook &L, bool noise) {
	if (L.soft5.x > 0.0)
		return mix(L.soft2.rgb, L.soft0.rgb, sqrt(saturate(v.y))) * (1.0 - 0.6 * smoothstep(0.0, 0.5, -v.y));
	float g1 = 0.37, g2 = 0.37;
	if (noise) {
		float a1 = L.clock2.x * 0.02, a2 = -L.clock2.x * 0.007;
		g1 = shadeSoftFbm(float2(v.x * cos(a1) - v.z * sin(a1), v.x * sin(a1) + v.z * cos(a1)) * 160.0);
		g2 = shadeSoftFbm(float2(v.x * cos(a2) - v.z * sin(a2), v.x * sin(a2) + v.z * cos(a2)) * 280.0);
	}
	float3 glow = (L.soft2.rgb * g1 + L.soft4.rgb * g2) * (1.0 - abs(v.y));
	glow *= 1.0 + max(0.0, 5.0 - distance(v.xz, float2(L.soft2.w, L.soft3.w)) * 8.0) * L.soft4.w;
	return (L.soft0.rgb + glow * shadeSoftFogify(v.y + 0.2, 0.05)) * (1.0 - shadeSoftFogify(max(v.y + 0.2, 0.0), 0.02));
}

static inline float3 shadeSoftEndFog(float3 c, float d, float y) {
	float k = 1.0 - exp(-3.0 * min(d / 32.0, 1.0)) + 0.0497;
	float lower = 30.0 + max(0.0, -y);
	return c * (1.0 - k * (1.0 - smoothstep(lower, lower + 10.0, y)));
}

static float shadeSoftStormDensity(float3 q, float r, float time) {
	float y = q.y;
	float lr = log(max(r, 10.0) / 50.0);
	float R = 45.0 + max(y - 90.0, 0.0) * 0.6, wr = (r - R) / (14.0 + 0.3 * R);
	float wall = exp(-wr * wr) * smoothstep(70.0, 130.0, y) * (1.0 - smoothstep(240.0, 330.0, y));
	float sp = atan2(q.z, q.x) + 2.2 * lr - time * 0.025, ay = (y - 150.0 + r * 0.15) / 50.0;
	float c = 0.5 + 0.5 * cos(2.0 * sp);
	float arms = c * c * c * smoothstep(40.0, 90.0, r) * (1.0 - smoothstep(220.0, 340.0, r)) * exp(-ay * ay);
	float shape = wall + arms * 0.9;
	if (shape < 0.02) return 0.0;
	float a = 1.2 * lr - time * 0.025;
	float ca = cos(a), sa = sin(a);
	float2 w = float2(q.x * ca - q.z * sa, q.x * sa + q.z * ca) * 0.022 + float2(y * 0.011, -y * 0.007);
	float n = 0.65 * shadeSoftValue(w) + 0.35 * shadeSoftValue(w * 2.7 + 31.0);
	return shape * smoothstep(0.3, 0.75, n) * 1.6;
}

static float4 shadeSoftStorm(float3 ro, float3 v, float tMax, int steps, float dither, constant ShadeLook &L) {
	const float RMAX = 340.0, Y0 = 45.0, Y1 = 330.0;
	float t0 = 0.0, t1 = tMax;
	if (abs(v.y) < 1e-5) {
		if (ro.y < Y0 || ro.y > Y1) return float4(0.0, 0.0, 0.0, 1.0);
	} else {
		float a = (Y0 - ro.y) / v.y, b = (Y1 - ro.y) / v.y;
		t0 = max(t0, min(a, b));
		t1 = min(t1, max(a, b));
	}
	float A = dot(v.xz, v.xz), B = dot(ro.xz, v.xz), C = dot(ro.xz, ro.xz) - RMAX * RMAX;
	if (A < 1e-8) {
		if (C > 0.0) return float4(0.0, 0.0, 0.0, 1.0);
	} else {
		float disc = B * B - A * C;
		if (disc <= 0.0) return float4(0.0, 0.0, 0.0, 1.0);
		float s = sqrt(disc);
		t0 = max(t0, (-B - s) / A);
		t1 = min(t1, (-B + s) / A);
	}
	if (t1 <= t0) return float4(0.0, 0.0, 0.0, 1.0);
	const float3 EYE = float3(0.0, 190.0, 0.0);
	float k = L.soft5.x, time = L.clock2.x, dt = (t1 - t0) / float(steps), t = t0 + dt * dither;
	float T = 1.0;
	float3 S = float3(0.0), lit0 = L.soft2.rgb * 2.0;
	for (int i = 0; i < steps; i++, t += dt) {
		float3 q = ro + v * t;
		float3 e = q - EYE;
		float de2 = dot(e, e);
		S += T * L.soft4.rgb * (exp(-de2 / 2450.0) * dt * 0.008 * k);
		float d = shadeSoftStormDensity(q, length(q.xz), time) * k;
		if (d > 1e-3) {
			float Ts = exp(-d * 0.025 * dt);
			S += T * (lit0 + L.soft4.rgb / (1.0 + de2 / 14400.0)) * (1.0 - Ts);
			T *= Ts;
		}
	}
	return float4(S, T);
}

static inline float shadeSoftDither(float3 x, constant ShadeFrame &f) {
	return fract(shadeSoftCell(x.xz * 3.1 + x.y * 1.7) + dot(f.jitter.xy, float2(5413.0, 3119.0)));
}

static inline float3 shadeSoftStars(float3 dir, constant ShadeLook &L) {
	float3 st = dir / (dir.y + length(dir.xz)) + float3(L.clock2.x * 1e-3, 0.0, 0.0);
	float2 cell = floor(st.xz * 512.0) / 512.0;
	float noise = fract(sin(dot(cell, float2(12.9898, 78.233))) * 43758.5453);
	return float3(max(0.0, noise - 1.0 + 0.004) * 25.0 * smoothstep(0.0, 0.1, st.y));
}

static inline float3 shadeSoftGlare(float3 v, constant ShadeFrame &f, constant ShadeLook &L) {
	float d = dot(v, f.sunDirWorld.xyz) * 0.5 + 0.5;
	return L.soft2.rgb * (d * d);
}

static inline float shadeSoftSkyDark(float3 v, constant ShadeLook &L) {
	return 1.0 - smoothstep(-1.0, -1.0 + max(L.soft5.y, 1e-4), -v.y) * L.soft5.x;
}

static inline float3 shadeSoftSky(float3 v, constant ShadeFrame &f, constant ShadeLook &L) {
	if (f.flags.x == SHADE_DIM_NETHER) return L.soft0.rgb;
	if (f.flags.x == SHADE_DIM_END) return shadeSoftEndSky(v, L, false);
	float up = max(v.y + 0.1, 0.0);
	return mix(L.soft0.rgb, L.soft1.rgb + shadeSoftGlare(v, f, L), 0.03 / (up * up + 0.03)) * shadeSoftSkyDark(v, L);
}

static float3 shadeLitSoft(half3 albedo, half3 n, half sky, half block, half shadow, bool thin, bool foliage, constant ShadeFrame &f,
                           constant ShadeLook &L, float3 v) {
	float3 N = thin ? float3(0.0, 1.0, 0.0) : float3(n);
	if (shadeSoftDims(f)) {
		float3 light = f.ambientBlock.rgb * pow(max(float(block), 0.0), 2.4);
		if (f.flags.x == SHADE_DIM_END) light += L.soft1.rgb + f.sunColor.rgb * (max(dot(N, f.lightDirWorld.xyz), 0.0) * float(shadow));
		else light += mix(L.soft2.rgb, L.soft1.rgb, N.y * 0.5 + 0.5);
		return float3(albedo) * light;
	}
	float s = float(sky), sh = float(shadow);
	float s4 = s * s * s * s;
	float3 Ld = f.lightDirWorld.xyz;
	float nl = dot(N, Ld) * s4;
	float3 sun = f.sunColor.rgb;
	float3 ambient = mix(float3(L.soft3.w), mix(L.soft1.rgb + shadeSoftGlare(N, f, L), L.soft0.rgb, N.y * 0.5 + 0.5), 0.4) * 0.85;
	float3 light = f.ambientBlock.rgb * pow(max(float(block), 0.0), 2.4) + mix(float3(f.ambientBlock.w), ambient, s) + sun * (max(nl, 0.0) * sh);
	if (thin || foliage) {
		float ph = dot(v, v) > 0.5 ? max(SHADE_SOFT_ISO, shadeSoftPhase(dot(v, Ld), 0.6)) : SHADE_SOFT_ISO;
		light += sun * (sh * exp(-1.5 * abs(nl)) * ph * 4.0 * s4);
	}
	if (SHADE_CAMERA_UNDERWATER(f)) light *= float3(0.35, 0.62, 0.8);
	return float3(albedo) * light;
}

static float3 shadeSoftAirFog(float3 c, float d, float y, float VdotL, constant ShadeLook &L) {
	float amount = L.soft0.w + L.soft5.z;
	if (amount < 1e-5) return c;
	float density = (0.12 + (1.0 - saturate((y - 60.0) / 40.0)) * 0.15) * amount * 0.25;
	const float scatter = 0.02, extinction = 0.0225;
	float fms = scatter * (1.0 - exp(-100.0 * density * extinction)) / extinction;
	float ms = SHADE_SOFT_ISO * fms / (1.0 - fms);
	float3 S = L.soft1.rgb * 0.3183099;
	if (L.soft2.w < 0.99) S += L.soft4.rgb * (0.5 * (shadeSoftPhase(VdotL, 0.6) + ms));
	if (L.soft4.w < 0.01) S += L.soft3.rgb * (L.soft2.w * 0.5 * (shadeSoftPhase(-VdotL, 0.6) + ms));
	float T = exp(-extinction * min(d, 128.0) * density);
	return c * T + S * ((1.0 - T) * scatter / extinction);
}

static float3 shadeSoftFog(float3 radiance, float3 p, float chunkFade, constant ShadeFrame &f, constant ShadeLook &L) {
	if (f.fogColor.a >= 0.5) return radiance;
	float d = length(p);
	float3 v = p / max(d, 1e-4);
	bool nether = f.flags.x == SHADE_DIM_NETHER, end = f.flags.x == SHADE_DIM_END;
	if (nether && L.soft5.x > 0.0) {
		// Russet: over about 100 blocks, at the ray's mean height: the lava's glow near the lava sea (y 32), the sky's colour high up
		float y = f.cameraBlock.y + f.cameraFract.y + p.y * 0.5;
		float low = exp(-max(y - 32.0, 0.0) / 40.0);
		radiance = mix(radiance, mix(L.soft0.rgb, L.soft4.rgb, low), (1.0 - exp(-d / 96.0)) * L.soft5.x);
	}
	float F = abs(L.soft5.w);
	if (L.soft5.w > 0.0) {
		float s = d / F;
		s *= s;
		if (!nether) {
			s *= s;
			s *= s;
		}
		float k = min(1.0, (1.0 - smoothstep(F - 32.0, F - 16.0, d)) * exp(-3.0 * s)) * (1.0 - chunkFade);
		if (k < 1.0) radiance = mix(end ? shadeSoftEndSky(v, L, true) : shadeSoftSky(v, f, L), radiance, k);
	}
	if (nether) return radiance;
	if (end) {
		radiance = shadeSoftEndFog(radiance, d, p.y + f.cameraBlock.y + f.cameraFract.y);
		if (L.soft5.x <= 0.0) return radiance;
		if (L.soft5.z > 0.0) radiance = mix(radiance, shadeSoftEndSky(v, L, false), 1.0 - exp(-d / L.soft5.z));
		float4 s = shadeSoftStorm(float3(f.cameraBlock.xyz) + f.cameraFract.xyz, v, d, 10, shadeSoftDither(p, f), L);
		return radiance * s.a + s.rgb;
	}
	float y = v.y * min(F, d) + f.cameraBlock.y + f.cameraFract.y;
	return shadeSoftAirFog(radiance, d, y, dot(v, f.sunDirWorld.xyz), L);
}

static float3 shadeSoftSkyPixel(float3 dir, constant ShadeFrame &f, constant ShadeLook &L) {
	float3 sky = shadeSoftSky(dir, f, L);
	float c = f.sunPath.y, s = f.sunPath.x;
	float3 P = float3(dir.x, c * dir.y + s * dir.z, c * dir.z - s * dir.y);
	float3 S = f.sunDirWorld.xyz;
	S = float3(S.x, c * S.y + s * S.z, c * S.z - s * S.y);
	float3 a = abs(P - S), b = abs(P + S);
	float3 objects = float3(5.0, 3.5, 0.8) * (1.0 - saturate((max3(a.x, a.y, a.z) - 0.065) / 0.01))
		+ float3(1.0, 1.5, 2.5) * (1.0 - saturate((max3(b.x, b.y, b.z) - 0.04) / 0.01));
	objects *= (1.0 - f.weather.x) * smoothstep(-0.03, 0.2, dir.y);
	if (dir.y > 0.0 && L.soft2.w > 0.0) objects += shadeSoftStars(dir, L) * (L.soft2.w * shadeSoftSkyDark(dir, L));
	return sky + objects;
}

static float3 shadeSoftEndSkyPixel(float3 dir, constant ShadeFrame &f, constant ShadeLook &L) {
	float3 sky = shadeSoftEndSky(dir, L, true);
	bool storm = L.soft5.x > 0.0;
	if (dir.y > 0.0 && !storm) sky += shadeSoftStars(dir, L);
	if (f.fogColor.a >= 0.5) return sky;
	float F = max(abs(L.soft5.w), 64.0);
	sky = shadeSoftEndFog(sky, F, dir.y * F + f.cameraBlock.y + f.cameraFract.y);
	if (!storm) return sky;
	float4 s = shadeSoftStorm(float3(f.cameraBlock.xyz) + f.cameraFract.xyz, dir, 1500.0, 16, shadeSoftDither(dir * 997.0, f), L);
	return sky * s.a + s.rgb;
}

static inline float3 shadeSoftSkyFog(float3 sky, float3 dir, constant ShadeFrame &f, constant ShadeLook &L) {
	if (f.fogColor.a >= 0.5) return sky;
	return shadeSoftAirFog(sky, 128.0, (dir.y + 1.7) * 50.0, dot(dir, f.sunDirWorld.xyz), L);
}

#endif
