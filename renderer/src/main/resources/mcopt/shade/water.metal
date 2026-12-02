// Modified for Russet: the player's water settings (colour, clarity, refraction, glint, foam) apply without HDR too (ShadeWaterIn.user);
// water seen from above with no floor drawn under it shows far terrain's water there (told by its depth against the surface's),
// or an average floor (shadeWaterAbove); the clarity divides the scattering too, not only the absorption.
// Copyright 2026 mcopt-shade contributors
//
// Licensed under the Apache License, Version 2.0 (the "License"); you may not use this file except in compliance with the
// License. You may obtain a copy of the License at http://www.apache.org/licenses/LICENSE-2.0. Unless required by applicable
// law or agreed to in writing, software distributed under the License is distributed on an "AS IS" BASIS, WITHOUT WARRANTIES
// OR CONDITIONS OF ANY KIND, either express or implied. See the License for the specific language governing permissions and
// limitations under the License.
//
// mcopt native shading: the water and reflections module (shader bible E14, E15 basics, E26 surface). Original code; the
// techniques are public (Schlick 1994, Walter et al. 2007 GGX, Beer-Lambert, McGuire & Mara 2014 screen-space ray
// marching, Tessendorf 2001 deep-water dispersion, caustics as the inverse Jacobian of the refracted light field).
//
// Assembled by ShadeMsl after shade_common.metal (mcopt.metal.shade.water.ShadeWater.prelude puts the SHADE_* defines in
// front) for the translucent terrain fragment; written as a self-contained include so other water renderers (far terrain,
// Distant Horizons' transparent pass) can call the same functions.
//
// UNITS AND SPACES: shade_common.metal's. Positions are camera-relative world (blocks), +y up. Colours are linear radiance
// BEFORE exposure (what shadeLit returns); the caller applies air fog and the output transform (M1: shadeFogAir +
// shadeFinish; M2 HDR: pre-exposure and the post tonemap). Depth is reversed-Z in [0, 1] (1 near, 0 = sky/clear).
//
// INPUTS (bound by mcwater.m on every shaded encoder, fragment stage):
//   texture(18) sceneCopy  the main pass's colour attachment 0, copied at the switch to translucent terrain: the opaque
//                          scene (sky, terrain, entities) without the translucents. M1: tone-mapped sRGB in RGBA8 (read
//                          back to radiance by shadeWaterSceneRadiance); M2 HDR: pre-exposed linear radiance (MCOPT_HDR or
//                          SHADE_HDR).
//   texture(19) depthCopy  the depth attachment at the same moment (Depth32Float, reversed-Z).
//   texture(20) waves      (SHADE_WAVE_BAKE) the baked wave field, RGBA16F SHADE_WAVE_BAKE_SIZE^2 mipmapped (slope xz, height, Laplacian)
//   texture(21) coarse     the SSR march's half-size nearest depth (R32F reversed-Z), made after the copy
//   buffer(23)  ShadeWaterParams (below). state.x == 1 only after this frame's copy: otherwise callers must not read the
//                          copies (they are 1x1 dummies or last frame's).
//   prev                   (M2 HDR, optional) last frame's finished HDR world (ShadeResources.prevScene: everything incl.
//                          clouds, translucents, Distant Horizons, pre-exposed with ShadeGpu.exposure.z). Where the caller
//                          gives it (ShadeWaterIn.prevExposure > 0), SSR hits take their colour from it (reprojected with
//                          prevViewProj) and the sky reflection reads the rendered sky on screen in the reflected direction
//                          (clouds, sun disc, stars, far LODs) instead of only the atmosphere LUT.
#ifndef MCOPT_SHADE_WATER
#define MCOPT_SHADE_WATER

#if defined(SHADE_LEAN_ABOVE) && defined(SHADE_WDEV_ON)
#undef SHADE_WDEV_IS
#define SHADE_WDEV_IS(f, k) (shadeWdev(f) == (k))
#endif
#ifdef SHADE_PRICE_OLD
#undef SHADE_SSR_HIER
#undef SHADE_WATER_PANO
#endif
#ifdef SHADE_PRICE_C8
#undef SHADE_SSRH_THIN
#undef SHADE_SSRH_BUDGET
#define SHADE_SSRH_BUDGET 8
#endif
#ifdef SHADE_PRICE_NOTHIN
#undef SHADE_SSRH_THIN
#endif
#ifdef SHADE_PRICE_B8
#undef SHADE_SSRH_BUDGET
#define SHADE_SSRH_BUDGET 8
#endif
#if defined(SHADE_LEAN_ABOVE) && defined(SHADE_OWN_TRANSLUCENT)
#if defined(SHADE_WOFF_REFL) && defined(SHADE_WATER_RHIST)
#undef SHADE_WOFF_REFL
#endif
#ifdef SHADE_WOFF_FAST
#undef SHADE_WATER_GLITTER
#undef SHADE_WATER_MIRROR_AA
#endif
#if defined(SHADE_WOFF_REFL) || defined(SHADE_WOFF_SSR)
#undef SHADE_SSR
#undef SHADE_SSRH_DEBUG
#endif
#if defined(SHADE_WOFF_REFL) || defined(SHADE_WOFF_SSR) || defined(SHADE_WOFF_PANO)
#undef SHADE_WATER_PANO
#endif
#if defined(SHADE_WOFF_REFL) || defined(SHADE_WOFF_RTR)
#undef SHADE_WATER_RTR
#endif
#ifdef SHADE_WOFF_SWELL
#undef SHADE_WATER_SWELL
#endif
#ifdef SHADE_WOFF_CAUSTICS
#undef SHADE_CAUSTICS
#endif
#if defined(SHADE_WOFF_FOAM) && defined(MCOPT_HDR) && defined(SHADE_SSR_PREV)
#undef SHADE_FOAM
#endif
#if !(defined(SHADE_WOFF_GLINT) && defined(MCOPT_HDR) && defined(SHADE_SSR_PREV))
#undef SHADE_WOFF_GLINT
#endif
#else
#undef SHADE_WOFF_REFL
#undef SHADE_WOFF_SSR
#undef SHADE_WOFF_GLINT
#undef SHADE_WOFF_WSHADOW
#undef SHADE_WOFF_FAST
#endif
#define SHADE_COLD __attribute__((noinline))
#ifndef SHADE_SSR_THICK_K
#define SHADE_SSR_THICK_K 1.0
#endif
#ifndef SHADE_SSR_BEHIND
#define SHADE_SSR_BEHIND 0
#endif
#ifndef SHADE_SSR_STEPS
#define SHADE_SSR_STEPS 16
#endif
#ifndef SHADE_SSR_SIDE
#define SHADE_SSR_SIDE 0.25
#endif
#ifndef SHADE_SSR_SIDE_END
#define SHADE_SSR_SIDE_END 0.0
#endif
#ifndef SHADE_SSR_TOP
#define SHADE_SSR_TOP 0.15
#endif

struct ShadeWaterParams {
	float4 still;
	float4 flow;
	float4 state;
	float4 tune;
	float4 swell;
	float4 swell2;
	float4 swell3;
	float4 rhist;
	float4 mirror;
	float4 far;
};

constant bool SO_WFAR_SET [[function_constant(41)]];
constant bool SO_WFAR = is_function_constant_defined(SO_WFAR_SET) && SO_WFAR_SET;
#if defined(SHADE_WFAR_SSR) && !defined(SHADE_WFAR_KEEP_SSR)
#define SHADE_FAR_NOSSR SO_WFAR
#else
#define SHADE_FAR_NOSSR false
#endif
#if defined(SHADE_WFAR_SKY) && !defined(SHADE_WFAR_KEEP_SKY)
#define SHADE_FAR_NOSKY SO_WFAR
#else
#define SHADE_FAR_NOSKY false
#endif
#if defined(SHADE_WFAR_SHADOW) && !defined(SHADE_WFAR_KEEP_SHADOW)
#define SHADE_FAR_NOSHADOW SO_WFAR
#else
#define SHADE_FAR_NOSHADOW false
#endif
#if defined(SHADE_WFAR_RTR) && !defined(SHADE_WFAR_KEEP_RTR)
#define SHADE_FAR_NORTR SO_WFAR
#else
#define SHADE_FAR_NORTR false
#endif
#if defined(SHADE_WFAR_DETAIL) && !defined(SHADE_WFAR_KEEP_DETAIL)
#define SHADE_FAR_NODETAIL SO_WFAR
#else
#define SHADE_FAR_NODETAIL false
#endif
#if defined(SHADE_WFAR_CAUS) && !defined(SHADE_WFAR_KEEP_CAUS)
#define SHADE_FAR_NOCAUS SO_WFAR
#else
#define SHADE_FAR_NOCAUS false
#endif
static inline float shadeWaterFarT(constant ShadeWaterParams &wp, float dist) {
	return wp.far.x > 0.0 ? smoothstep(wp.far.x - wp.far.y, wp.far.x, dist) : 0.0;
}
static half shadeWaterShadowFar(depth2d_array<float> map, sampler cmp, constant ShadeFrame &f, float3 p, half3 n) {
	if (f.flags.z == 0 || shadeDev(f, SHADE_DEV_NO_SHADOW)) return half(1.0);
	float3 L = f.lightDirWorld.xyz;
	float nl = dot(float3(n), L);
	if (nl <= 0.0) return half(1.0);
	float tanT = clamp(sqrt(max(1.0 - nl * nl, 0.0)) / max(nl, 0.02), 0.0, 12.0);
	float3 dir = float3(n) * 0.75 + L * (0.5 + 0.75 * tanT);
	float4 c0 = f.shadowViewProj[1] * float4(p + dir * f.cascadeSplits.w, 1.0);
	float m = max(abs(c0.x), abs(c0.y));
	if (c0.z <= 0.0 || c0.z >= 1.0) m = 2.0;
	if (m >= 1.0) return shadeShadow(map, cmp, f, p, n, false);
	float s = map.sample_compare(cmp, shadeShadowUV(c0.xyz), 1u, c0.z);
	return half(mix(s, 1.0, smoothstep(0.85, 1.0, m)));
}

#ifdef SHADE_WATER_RHIST
#define SHADE_RH_PARAMS , texture2d<half> rhPrev, texture2d<half, access::write> rhOut
#define SHADE_RH_ARGS , rhPrev, rhOut
#else
#define SHADE_RH_PARAMS
#define SHADE_RH_ARGS
#endif

constexpr sampler shadeWaterLinear(filter::linear, address::clamp_to_edge, coord::normalized);

static inline int shadeWaterSprite(float2 uv, constant ShadeWaterParams &wp) {
	if (wp.still.z <= 0.0) return -1;
	if (all(uv >= wp.still.xy) && all(uv <= wp.still.zw)) return 1;
	if (all(uv >= wp.flow.xy) && all(uv <= wp.flow.zw)) return 2;
	return 0;
}

static inline float shadeLinearW(float z, constant ShadeFrame &f) {
	return f.proj[3][2] / max(z + f.proj[2][2], 1e-7);
}

#define SHADE_WATER_SKY_W 1e6
#define SHADE_WATER_GUESS_DEPTH 16.0 // Russet: blocks of water over a floor that isn't drawn (shadeWaterAbove)
static inline float shadeWaterSceneW(depth2d<float> depth, uint2 px, constant ShadeFrame &f) {
	float z = depth.read(px);
	return z > 0.0 ? shadeLinearW(z, f) : SHADE_WATER_SKY_W;
}

static inline float shadeWaterCoarseW(texture2d<float> hz, uint2 px, constant ShadeFrame &f) {
	float z = hz.read(px >> 1).r;
	return z > 0.0 ? shadeLinearW(z, f) : SHADE_WATER_SKY_W;
}

fragment float shade_water_hz_fs(float4 pos [[position]], depth2d<float> d [[texture(0)]]) {
	constexpr sampler g(coord::normalized, filter::nearest, address::clamp_to_edge);
	float2 p = float2(uint2(pos.xy) * 2u);
	float4 z = d.gather(g, (p + 1.0) / float2(d.get_width(), d.get_height()));
	return max(max(z.x, z.y), max(z.z, z.w));
}

static inline float3 shadeWaterDisplayRadiance(half3 stored, float exposure) {
	float3 o = float3(shadeToLinear(stored));
	float mo = max(max(o.r, o.g), max(o.b, 1e-5));
	float tm = min(mo, 0.9985);
	float y = (tm + sqrt(tm * tm + 0.024144 * tm)) * (1.0 / 2.012);
	float m = -log2(max(1.0 - y, 1e-4)) * (0.69314718 / 1.1);
	return o * (m / mo) / max(exposure, 1e-6);
}

static inline float3 shadeWaterSceneRadiance(half3 stored, float exposure) {
#if defined(MCOPT_HDR) || defined(SHADE_HDR)
	return float3(stored) / max(exposure, 1e-6);
#else
	return shadeWaterDisplayRadiance(stored, exposure);
#endif
}

#if defined(SHADE_WATER_TAA) && !defined(SHADE_SSR_JITTER_STILL)
#define SHADE_WATER_NOISE_FRAME(f) ((f).flags2.x)
#else
#define SHADE_WATER_NOISE_FRAME(f) 0
#endif

static inline float2 shadeWaterRenderSize(constant ShadeFrame &f, float2 textureSize) {
#ifdef SHADE_WATER_SUBRECT
	return min(f.screen.xy, textureSize);
#else
	return textureSize;
#endif
}

#define SHADE_WAVE_COUNT 7
constant float4 SHADE_WAVES[SHADE_WAVE_COUNT] = {
	float4( 0.920,  0.392, 8.70, 0.060),
	float4( 0.616,  0.788, 5.90, 0.040),
	float4( 0.993, -0.118, 3.70, 0.024),
	float4( 0.309,  0.951, 2.45, 0.015),
	float4( 0.809, -0.588, 1.55, 0.009),
	float4(-0.182,  0.983, 1.00, 0.0055),
	float4( 0.707,  0.707, 0.62, 0.0032),
};
constant float SHADE_WAVE_PHASE[SHADE_WAVE_COUNT] = {0.0, 1.7, 4.1, 2.3, 5.2, 0.6, 3.4};

static inline float shadeWaterTime(constant ShadeFrame &f) { return f.sunPath.w; }
#define SHADE_WATER_CLOCK_WRAP 4096.0
static inline float shadeWaterOmega(float w) {
	return rint(w * (SHADE_WATER_CLOCK_WRAP / 6.2831853)) * (6.2831853 / SHADE_WATER_CLOCK_WRAP);
}
#define SHADE_WATER_FLOW_SPEED 1.40625

static inline float2 shadeWaterXZ(float2 rel, constant ShadeFrame &f) {
	return rel + f.cameraFract.xz + fmod(f.cameraBlock.xz, 2048.0);
}

#define SHADE_WAVE_TILE 64.0
constant int2 SHADE_WAVE_LATTICE[SHADE_WAVE_COUNT] = {
	int2(7, 3), int2(7, 9), int2(17, -2), int2(8, 25), int2(33, -24), int2(-12, 63), int2(73, 73),
};
constant int2 SHADE_WAVE_CREST_LATTICE[3] = { int2(-1, 1), int2(-2, 1), int2(0, 4) };
#define SHADE_WAVE_EXTRA 7
constant int3 SHADE_WAVE_EXTRA_LATTICE[SHADE_WAVE_EXTRA] = {
	int3(5, -1, 330), int3(-3, 8, 260), int3(10, -10, 180), int3(4, 13, 150), int3(19, 11, 110), int3(-20, 25, 75), int3(45, 20, 50),
};

static float2 shadeWavesTiled(float2 x, float t, float speed, float phase, thread float &height, bool extras = true) {
	float2 g = 0.0;
	height = 0.0;
	const float base = 6.2831853 / SHADE_WAVE_TILE;
#ifdef SHADE_WATER_SMOOTH
	float2 warp = float2(sin(dot(float2(2.0, 1.0) * base, x) + t * shadeWaterOmega(0.05 * speed) + phase),
	                     sin(dot(float2(-1.0, 3.0) * base, x) - t * shadeWaterOmega(0.04 * speed) + 1.3 + phase)) * 1.7
	             + float2(sin(dot(float2(5.0, -3.0) * base, x) + t * shadeWaterOmega(0.09 * speed) + 2.1),
	                      sin(dot(float2(4.0, 6.0) * base, x) - t * shadeWaterOmega(0.07 * speed) + 0.4)) * 0.6;
	x += warp;
#endif
	for (int i = 0; i < SHADE_WAVE_COUNT; i++) {
		float2 kv = float2(SHADE_WAVE_LATTICE[i]) * base;
		float k = length(kv);
		float2 dir = kv / k;
		float a = SHADE_WAVES[i].w * (i == 0 ? 0.75 : i == 1 ? 0.8 : 1.0);
		if (i < 3) a *= 0.55 + 0.45 * sin(dot(float2(SHADE_WAVE_CREST_LATTICE[i]) * base, x) + SHADE_WAVE_PHASE[i] * 2.3 + phase + t * shadeWaterOmega(0.13 * speed));
		float omega = shadeWaterOmega(sqrt(9.81 * k) * 0.62 * speed);
		float th = dot(kv, x) + omega * t + SHADE_WAVE_PHASE[i] + phase;
		float c;
		float s = sincos(th, c);
		float e = float(exp2(half(s - 1.0) * 1.442695h));
		g += dir * (a * k * c * e);
		height += a * e;
		x -= dir * (c * e * a * 1.6);
	}
	for (int i = 0; i < (extras ? SHADE_WAVE_EXTRA : 0); i++) {
		int3 l = SHADE_WAVE_EXTRA_LATTICE[i];
		float2 kv = float2(l.xy) * base;
		float k = length(kv);
		float a = float(l.z) * 1e-4;
		float th = dot(kv, x) + shadeWaterOmega(sqrt(9.81 * k) * 0.62 * speed) * t + float(i) * 2.17 + phase;
		float c;
		float s = sincos(th, c);
		float e = float(exp2(half(s - 1.0) * 1.442695h));
		g += kv * (a * c * e);
		height += a * e;
	}
	return g;
}

#ifndef SHADE_WAVE_BAKE_SIZE
#define SHADE_WAVE_BAKE_SIZE 1024
#endif
fragment half4 shade_water_bake_fs(float4 pos [[position]], constant ShadeFrame &f [[buffer(16)]]) {
	float2 x = pos.xy * (SHADE_WAVE_TILE / float(SHADE_WAVE_BAKE_SIZE));
	float height;
	float2 g = shadeWavesTiled(x, shadeWaterTime(f), 1.0, 0.0, height);
	return half4(half2(g), half(height), 0.0h);
}
#define SHADE_WATER_DETAIL_SPEED 1.82
#ifndef SHADE_WATER_DETAIL_SIZE
#define SHADE_WATER_DETAIL_SIZE 256
#endif
fragment half4 shade_water_bake_detail_fs(float4 pos [[position]], constant ShadeFrame &f [[buffer(16)]]) {
	float2 x = pos.xy * (SHADE_WAVE_TILE / float(SHADE_WATER_DETAIL_SIZE));
	float height;
#ifdef SHADE_WATER_DETAIL_EXTRAS
	float2 g = shadeWavesTiled(x, shadeWaterTime(f), SHADE_WATER_DETAIL_SPEED, 2.4, height, true);
#else
	float2 g = shadeWavesTiled(x, shadeWaterTime(f), SHADE_WATER_DETAIL_SPEED, 2.4, height, false);
#endif
	return half4(half2(g), half(height), 0.0h);
}
constexpr sampler shadeWaveSampler(filter::linear, mip_filter::linear, address::repeat, max_anisotropy(4));

static float2 shadeWaves(float2 x, float t, float strength, float footprint, thread float &lap, thread float &height) {
	float2 g = 0.0;
	lap = 0.0;
	height = 0.0;
	for (int i = 0; i < SHADE_WAVE_COUNT; i++) {
		float4 w = SHADE_WAVES[i];
		float lod = saturate(w.z / max(footprint * 3.0, 1e-4) - 1.0);
		float k = 6.2831853 / w.z;
		float a = w.w * strength * lod;
		if (a * k < 2e-4) continue;
		if (i < 3) a *= 0.55 + 0.45 * sin(k * 0.21 * dot(float2(-w.y, w.x), x) + SHADE_WAVE_PHASE[i] * 2.3 + t * shadeWaterOmega(0.13));
		float omega = shadeWaterOmega(sqrt(9.81 * k) * 0.62);
		float th = k * dot(w.xy, x) + omega * t + SHADE_WAVE_PHASE[i];
		float c;
		float s = sincos(th, c);
		float e = exp(s - 1.0);
		float dh = a * k * c * e;
		g += w.xy * dh;
		lap += a * k * k * (c * c - s) * e;
		height += a * e;
		x -= w.xy * (c * e * a * 1.6);
	}
	return g;
}

static inline bool shadeSsrSegment(float3 p0, float3 r, float maxDist, constant ShadeFrame &f, thread float3 &s0, thread float3 &ds,
                                   thread bool &screenEnd) {
	float4 c0 = f.viewProj * float4(p0, 1.0);
	float4 dc = f.viewProj * float4(r, 0.0);
	float len = maxDist;
	if (dc.w < 0.0) len = min(len, (c0.w - 0.1) / -dc.w * 0.95);
	if (len <= 0.05 || c0.w <= 0.05) return false;
	float4 c1 = c0 + dc * len;
	s0 = c0.xyz / c0.w;
	float3 s1 = c1.xyz / c1.w;
	float2 d = s1.xy - s0.xy;
#ifdef SHADE_SSR_EDGE
	const float side = 1.0 + SHADE_SSR_SIDE, top = 1.0 + SHADE_SSR_TOP;
#else
	const float side = 1.0, top = 1.0;
#endif
	float tx = d.x > 1e-6 ? (side - s0.x) / d.x : d.x < -1e-6 ? (-side - s0.x) / d.x : 1e6;
	float ty = d.y > 1e-6 ? (top - s0.y) / d.y : d.y < -1e-6 ? (-1.0 - s0.y) / d.y : 1e6;
	float tEnd = min(1.0, min(tx, ty));
	if (tEnd <= 0.0) return false;
	screenEnd = tEnd < 1.0;
	ds = (s1 - s0) * tEnd;
	return true;
}

#ifdef SHADE_SSR_QUAD
#define SHADE_SSR_N (SHADE_SSR_STEPS / 4 > 2 ? SHADE_SSR_STEPS / 4 : 2)
#else
#define SHADE_SSR_N SHADE_SSR_STEPS
#endif
#if defined(SHADE_SSR_RAWZ) && !defined(SHADE_SSR_NORAWZ) && defined(SHADE_LEAN_ABOVE)
static inline float shadeSsrZ(depth2d<float> depth, float3 s, float2 size) {
	return depth.read(uint2(clamp((s.xy * 0.5 + 0.5) * size, float2(0.0), size - 1.0)));
}
static inline float shadeSsrT(float u) { return u * (0.35 + 0.65 * u); }
static float4 shadeSsrMarch(float3 s0, float3 ds, bool screenEnd, int chunk, int chunks, float jitter, constant ShadeFrame &f,
                            depth2d<float> depth, texture2d<float> hz) {
	float2 size = shadeWaterRenderSize(f, float2(depth.get_width(), depth.get_height()));
	float A = f.proj[2][2], B = f.proj[3][2];
	const int n = SHADE_SSR_N;
	float inv = 1.0 / float(n * chunks);
	float base = float(chunk * n) - jitter;
	float zs[SHADE_SSR_N + 1];
	for (int i = 1; i <= n; i++) {
		float3 s = s0 + ds * shadeSsrT((base + float(i)) * inv);
		zs[i] = hz.read(uint2(clamp((s.xy * 0.5 + 0.5) * size, float2(0.0), size - 1.0)) >> 1).r;
	}
	float thickK = SHADE_SSR_THICK_K;
	bool behind = SHADE_SSR_BEHIND != 0;
	if (SHADE_WDEV_IS(f, SHADE_WDEV_SSR_OLD)) { thickK = 1.0; behind = false; }
	if (SHADE_WDEV_IS(f, SHADE_WDEV_SSR_THICK)) { thickK = 3.0; behind = false; }
	if (SHADE_WDEV_IS(f, SHADE_WDEV_SSR_BEHIND)) { thickK = 1.0; behind = true; }
	if (SHADE_WDEV_IS(f, SHADE_WDEV_SSR_BOTH)) { thickK = 3.0; behind = true; }
#ifdef SHADE_SSR_LEAN2
	float hiBack = -1.0;
#else
	float4 back = float4(0.0, 0.0, 0.0, -1.0);
#endif
	for (int i = 1; i <= n; i++) {
		float hi = shadeSsrT((base + float(i)) * inv);
		if (s0.z + ds.z * hi > zs[i]) continue;
		float lo = shadeSsrT(max(base + float(i - 1), 0.0) * inv);
		float tPrev = lo;
#ifdef SHADE_SSR_LEAN2
		float zHi = -1.0;
		for (int j = 0; j < 2; j++) {
			float m1 = 0.5 * (lo + hi), ma = 0.5 * (lo + m1), mb = 0.5 * (m1 + hi);
			float3 s1 = s0 + ds * m1, sa = s0 + ds * ma, sb = s0 + ds * mb;
			float z1 = shadeSsrZ(depth, s1, size), za = shadeSsrZ(depth, sa, size), zb = shadeSsrZ(depth, sb, size);
			if (s1.z <= z1) {
				hi = m1;
				zHi = z1;
				if (sa.z <= za) { hi = ma; zHi = za; } else lo = ma;
			} else {
				lo = m1;
				if (sb.z <= zb) { hi = mb; zHi = zb; } else lo = mb;
			}
		}
		float3 sh = s0 + ds * hi;
		float2 uv = sh.xy * 0.5 + 0.5;
		float zh = zHi >= 0.0 ? zHi : shadeSsrZ(depth, sh, size);
#else
		for (int j = 0; j < 4; j++) {
			float m = 0.5 * (lo + hi);
			float3 sm = s0 + ds * m;
			if (sm.z <= shadeSsrZ(depth, sm, size)) hi = m; else lo = m;
		}
		float3 sh = s0 + ds * hi;
		float2 uv = sh.xy * 0.5 + 0.5;
		float zh = shadeSsrZ(depth, sh, size);
#endif
		if (sh.z > zh) continue;
		float wh = zh > 0.0 ? B / max(zh + A, 1e-7) : SHADE_WATER_SKY_W;
		float wr = B / max(sh.z + A, 1e-7);
		float wp = B / max(s0.z + ds.z * tPrev + A, 1e-7);
		float thick = 0.3 + 0.02 * wh + abs(wr - wp) * thickK;
		if (wh < SHADE_WATER_SKY_W && wr - wh < thick) {
#ifdef SHADE_SSR_EDGE
			float off = abs(sh.x) - 1.0, offT = sh.y - 1.0;
			float fade = smoothstep(0.0, 0.07, uv.y) * mix(1.0, SHADE_SSR_SIDE_END, saturate(off / SHADE_SSR_SIDE) * saturate(off / SHADE_SSR_SIDE)) * (1.0 - smoothstep(0.0, SHADE_SSR_TOP, offT));
			fade *= mix(1.0, saturate((wh / max(wr, 1e-3) - 0.5) * 4.0), saturate(max(off, offT) * 20.0));
			if (!behind) fade *= 1.0 - smoothstep(0.6, 1.0, (wr - wh) / thick);
			uv.x = clamp(uv.x, 0.5 / size.x, 1.0 - 0.5 / size.x);
			uv.y = min(uv.y, 1.0 - 0.5 / size.y);
			if (!screenEnd) fade *= 1.0 - smoothstep(0.85, 1.0, wr / max(B / max(s0.z + ds.z + A, 1e-7), 1e-3));
#else
			float2 edge = smoothstep(0.0, 0.07, min(uv, 1.0 - uv));
			float fade = edge.x * edge.y * (1.0 - smoothstep(0.6, 1.0, (wr - wh) / thick));
			if (!screenEnd) fade *= 1.0 - smoothstep(0.75, 1.0, hi);
#endif
			return float4(uv, fade, hi);
		}
#ifdef SHADE_SSR_LEAN2
		if (behind && hiBack < 0.0 && wh < SHADE_WATER_SKY_W && wh > B / max(s0.z + A, 1e-7)) hiBack = hi;
	}
	if (hiBack < 0.0) return float4(0.0, 0.0, 0.0, -1.0);
	float3 sh = s0 + ds * hiBack;
	float2 uv = sh.xy * 0.5 + 0.5;
	float zh = shadeSsrZ(depth, sh, size);
	float wh = zh > 0.0 ? B / max(zh + A, 1e-7) : SHADE_WATER_SKY_W;
	float wr = B / max(sh.z + A, 1e-7);
	float off = abs(sh.x) - 1.0, offT = sh.y - 1.0;
	float bf = smoothstep(0.0, 0.07, uv.y) * mix(1.0, SHADE_SSR_SIDE_END, saturate(off / SHADE_SSR_SIDE) * saturate(off / SHADE_SSR_SIDE)) * (1.0 - smoothstep(0.0, SHADE_SSR_TOP, offT));
	bf *= mix(1.0, saturate((wh / max(wr, 1e-3) - 0.5) * 4.0), saturate(max(off, offT) * 20.0));
	if (!screenEnd) bf *= 1.0 - smoothstep(0.85, 1.0, wr / max(B / max(s0.z + ds.z + A, 1e-7), 1e-3));
	return float4(clamp(uv.x, 0.5 / size.x, 1.0 - 0.5 / size.x), min(uv.y, 1.0 - 0.5 / size.y), bf, hiBack + 10.0);
#else
		if (behind && back.w < 0.0 && wh < SHADE_WATER_SKY_W && wh > B / max(s0.z + A, 1e-7)) {
			float off = abs(sh.x) - 1.0;
			float bf = smoothstep(0.0, 0.07, min(uv.y, 1.0 - uv.y)) * mix(1.0, SHADE_SSR_SIDE_END, saturate(off / SHADE_SSR_SIDE) * saturate(off / SHADE_SSR_SIDE));
			bf *= mix(1.0, saturate((wh / max(wr, 1e-3) - 0.5) * 4.0), saturate(off * 20.0));
			if (!screenEnd) bf *= 1.0 - smoothstep(0.85, 1.0, wr / max(B / max(s0.z + ds.z + A, 1e-7), 1e-3));
			back = float4(clamp(uv.x, 0.5 / size.x, 1.0 - 0.5 / size.x), uv.y, bf, hi + 10.0);
		}
	}
	return back;
#endif
}
#else
static float4 shadeSsrMarch(float3 s0, float3 ds, bool screenEnd, int chunk, int chunks, float jitter, constant ShadeFrame &f,
                            depth2d<float> depth, texture2d<float> hz) {
	float2 size = shadeWaterRenderSize(f, float2(depth.get_width(), depth.get_height()));
	float A = f.proj[2][2], B = f.proj[3][2];
	const int n = SHADE_SSR_N;
	float inv = 1.0 / float(n * chunks);
	float u0 = max(float(chunk * n) - jitter, 0.0) * inv;
	float ts[SHADE_SSR_N + 1], ws[SHADE_SSR_N + 1];
	ts[0] = u0 * (0.35 + 0.65 * u0);
	ws[0] = 0.0;
	for (int i = 1; i <= n; i++) {
		float u = (float(chunk * n + i) - jitter) * inv;
		ts[i] = u * (0.35 + 0.65 * u);
		float3 s = s0 + ds * ts[i];
		ws[i] = shadeWaterCoarseW(hz, uint2(clamp((s.xy * 0.5 + 0.5) * size, float2(0.0), size - 1.0)), f);
	}
	for (int i = 1; i <= n; i++) {
		if (B / max(s0.z + ds.z * ts[i] + A, 1e-7) < ws[i]) continue;
		float lo = ts[i - 1], hi = ts[i];
		for (int j = 0; j < 4; j++) {
			float m = 0.5 * (lo + hi);
			float3 sm = s0 + ds * m;
			float wm = shadeWaterSceneW(depth, uint2(clamp((sm.xy * 0.5 + 0.5) * size, float2(0.0), size - 1.0)), f);
			if (B / max(sm.z + A, 1e-7) >= wm) hi = m; else lo = m;
		}
		float3 sh = s0 + ds * hi;
		float2 uv = sh.xy * 0.5 + 0.5;
		float wh = shadeWaterSceneW(depth, uint2(clamp(uv * size, float2(0.0), size - 1.0)), f);
		float wr = B / max(sh.z + A, 1e-7);
		if (wr < wh) continue;
		float wp = B / max(s0.z + ds.z * ts[i - 1] + A, 1e-7);
		float thick = 0.3 + 0.02 * wh + abs(wr - wp);
		if (wh < SHADE_WATER_SKY_W && wr - wh < thick) {
#ifdef SHADE_SSR_EDGE
			float off = abs(sh.x) - 1.0, offT = sh.y - 1.0;
			float fade = smoothstep(0.0, 0.07, uv.y) * mix(1.0, SHADE_SSR_SIDE_END, saturate(off / SHADE_SSR_SIDE) * saturate(off / SHADE_SSR_SIDE)) * (1.0 - smoothstep(0.0, SHADE_SSR_TOP, offT));
			fade *= mix(1.0, saturate((wh / max(wr, 1e-3) - 0.5) * 4.0), saturate(max(off, offT) * 20.0));
			fade *= 1.0 - smoothstep(0.6, 1.0, (wr - wh) / thick);
			uv.x = clamp(uv.x, 0.5 / size.x, 1.0 - 0.5 / size.x);
			uv.y = min(uv.y, 1.0 - 0.5 / size.y);
			if (!screenEnd) fade *= 1.0 - smoothstep(0.85, 1.0, wr / max(B / max(s0.z + ds.z + A, 1e-7), 1e-3));
#else
			float2 edge = smoothstep(0.0, 0.07, min(uv, 1.0 - uv));
			float fade = edge.x * edge.y * (1.0 - smoothstep(0.6, 1.0, (wr - wh) / thick));
			if (!screenEnd) fade *= 1.0 - smoothstep(0.75, 1.0, hi);
#endif
			return float4(uv, fade, hi);
		}
	}
	return float4(0.0, 0.0, 0.0, -1.0);
}

#endif

static inline float shadeQuadSum(float v) { v += quad_shuffle_xor(v, 1); return v + quad_shuffle_xor(v, 2); }
static inline float3 shadeQuadSum(float3 v) { v += quad_shuffle_xor(v, 1); return v + quad_shuffle_xor(v, 2); }
static inline float shadeQuadMin(float v) { v = min(v, quad_shuffle_xor(v, 1)); return min(v, quad_shuffle_xor(v, 2)); }
static inline float shadeQuadMax(float v) { v = max(v, quad_shuffle_xor(v, 1)); return max(v, quad_shuffle_xor(v, 2)); }
static inline float4 shadeQuadSum(float4 v) { v += quad_shuffle_xor(v, 1); return v + quad_shuffle_xor(v, 2); }
static inline uint shadeQuadOr(uint v) { v |= quad_shuffle_xor(v, 1); return v | quad_shuffle_xor(v, 2); }

#ifdef SHADE_SSR_HIER
#ifndef SHADE_SSRH_THICK
#define SHADE_SSRH_THICK 2.0
#endif
#ifndef SHADE_SSRH_BUDGET
#define SHADE_SSRH_BUDGET 32
#endif
#define SHADE_SSRH_N0 20

struct ShadeSsrPyrBuild {
	int4 a;
	int4 b;
};
fragment float4 shade_water_pyr_fs(float4 pos [[position]], depth2d<float> d [[texture(0)]], constant ShadeSsrPyrBuild &u [[buffer(0)]]) {
	constexpr sampler g(coord::normalized, filter::nearest, address::clamp_to_edge);
	int2 valid = max(u.b.xy, int2(2));
	int2 lo = min(int2(pos.xy) * 8, valid - 1), hi = min(lo + 7, valid - 1);
	float2 inv = 1.0 / float2(d.get_width(), d.get_height());
	float zn = 0.0, zf = 1.0;
	for (int y = lo.y; y <= hi.y; y += 2) {
		int gy = min(y, valid.y - 2);
		for (int x = lo.x; x <= hi.x; x += 2) {
			float4 z = d.gather(g, (float2(float(min(x, valid.x - 2)), float(gy)) + 1.0) * inv);
			zn = max(zn, max(max(z.x, z.y), max(z.z, z.w)));
			zf = min(zf, min(min(z.x, z.y), min(z.z, z.w)));
		}
	}
	return float4(zn > 0.0 ? zn * (1.0 + 1.0 / 1024.0) + 6.0e-8 : 0.0, max(zf * (1.0 - 1.0 / 1024.0) - 6.0e-8, 0.0), 0.0, 0.0);
}
fragment float4 shade_water_pyr2_fs(float4 pos [[position]], texture2d<float> b [[texture(0)]], constant ShadeSsrPyrBuild &u [[buffer(0)]]) {
	int2 valid = max(u.b.xy, int2(1));
	int2 t = int2(pos.xy) - u.a.yz;
	int2 lo = clamp(t * u.a.x - u.a.w, int2(0), valid - 1), hi = clamp(t * u.a.x + (u.a.x - 1 + u.a.w), int2(0), valid - 1);
	float2 o = float2(0.0, 1.0);
	for (int y = lo.y; y <= hi.y; y++) {
		for (int x = lo.x; x <= hi.x; x++) {
			float2 v = b.read(uint2(x, y)).xy;
			o = float2(max(o.x, v.x), min(o.y, v.y));
		}
	}
	return float4(o, 0.0, 0.0);
}

static inline float2 shadeSsrhRange16(texture2d<float> pyr, float2 px) { return pyr.read(uint2(px) >> 4u).xy; }
static inline float2 shadeSsrhRange128(texture2d<float> pyr, float2 px, uint row) { return pyr.read((uint2(px) >> 7u) + uint2(0u, row)).xy; }

static inline float shadeSsrhY(float2 px, float z, float2 size, constant ShadeFrame &f) {
	float4 v = float4((floor(clamp(px, float2(0.0), size - 1.0)) + 0.5) / size * 2.0 - 1.0, z, 1.0);
	return dot(float4(f.invViewProj[0].y, f.invViewProj[1].y, f.invViewProj[2].y, f.invViewProj[3].y), v)
		/ dot(float4(f.invViewProj[0].w, f.invViewProj[1].w, f.invViewProj[2].w, f.invViewProj[3].w), v);
}

#define SHADE_SSRH_THIN_W 48.0
static inline bool shadeSsrhSmall(depth2d<float> depth, float2 px, float2 dir, float wh, float pxB, float2 top, float A, float B) {
	float e = pxB / max(wh, 0.05);
	if (e < 6.0) return false;
	float tol = 0.4 + 0.04 * wh;
	float2 n = float2(-dir.y, dir.x);
	for (int i = 0; i < 8; i++) {
		float2 dq = (i & 1) != 0 ? (dir + ((i & 2) != 0 ? n : -n)) * 0.7071 : ((i & 2) != 0 ? n : dir);
		if ((i & 4) != 0) dq = -dq;
		float za = depth.read(uint2(clamp(px + dq * (0.45 * e), float2(0.0), top)));
		float zb = depth.read(uint2(clamp(px + dq * (0.8 * e), float2(0.0), top)));
		if ((za > 0.0 && abs(B / max(za + A, 1e-7) - wh) < tol) || (zb > 0.0 && abs(B / max(zb + A, 1e-7) - wh) < tol)) return false;
	}
	return true;
}
static inline float shadeSsrhThin(float wh, float wp, float stepW) {
	float slope = abs(wp - wh);
	return 0.1 + 0.015 * wh + stepW * 1.5 + (slope < 0.3 + 0.03 * wh ? slope : 0.0);
}

#ifdef SHADE_SSRH_DEBUG
#define SHADE_SSRH_COUNT(c) (shadeSsrhDebug.c += 1.0)
#else
#define SHADE_SSRH_COUNT(c)
#endif
static float4 shadeSsrTrace(float3 s0, float3 ds, bool screenEnd, float yFloor, constant ShadeFrame &f, depth2d<float> depth, texture2d<float> pyr
#ifdef SHADE_SSRH_DEBUG
                            , thread float3 &shadeSsrhDebug
#endif
                            ) {
	float2 tex = float2(depth.get_width(), depth.get_height());
	float2 size = shadeWaterRenderSize(f, tex);
	float A = f.proj[2][2], B = f.proj[3][2];
	float2 a = (s0.xy * 0.5 + 0.5) * size, d = ds.xy * 0.5 * size;
	float2 top = size - 1.0;
	int n0 = clamp(int(ceil(length(d) * (1.0 / 128.0))), 1, SHADE_SSRH_N0);
	uint org = uint((int(tex.y) + 15) / 16);
	float inv0 = 1.0 / float(n0), inv1 = inv0 * 0.125, inv2 = inv1 * 0.125;
	float wStart = B / max(s0.z + A, 1e-7);
	float zFg = ds.z <= 0.0 ? (B / max(wStart - 0.15, 0.05) - A) : 2.0;
	bool front = true;
#if SHADE_SSR_BEHIND
	float tBack = -1.0;
#endif
	float2 dirO = d / max(length(d), 1e-6);
	float pxB = 0.5 * size.y * abs(f.proj[1][1]);
	int budget = SHADE_SSRH_BUDGET;
	for (int i = 0; i < n0 && budget > 0; i++) {
		float ta = float(i) * inv0;
		float za = s0.z + ds.z * ta, zb = za + ds.z * inv0;
		float2 r0 = shadeSsrhRange128(pyr, clamp(a + d * (ta + 0.5 * inv0), float2(0.0), top), org);
		if (min(za, zb) > r0.x || r0.x <= 0.0) { front = true; continue; }
		if (!front && max(za, zb) < r0.y) continue;
		SHADE_SSRH_COUNT(y);
		float2 r1[8];
		for (int j = 0; j < 8; j++) r1[j] = shadeSsrhRange16(pyr, clamp(a + d * (ta + (float(j) + 0.5) * inv1), float2(0.0), top));
		for (int j = 0; j < 8 && budget > 0; j++) {
			float t1 = ta + float(j) * inv1;
			float z1a = s0.z + ds.z * t1, z1b = z1a + ds.z * inv1;
			if (min(z1a, z1b) > r1[j].x || r1[j].x <= 0.0) { front = true; continue; }
			if (!front && max(z1a, z1b) < r1[j].y) continue;
			budget--;
			SHADE_SSRH_COUNT(x);
			float zs[9];
			for (int k = 0; k < 9; k++) zs[k] = depth.read(uint2(clamp(a + d * (t1 + float(k) * inv2), float2(0.0), top)));
			for (int k = 0; k < 9; k++) {
				float t = t1 + float(k) * inv2;
				float zr = s0.z + ds.z * t;
				bool fr = zr > zs[k] || zs[k] > zFg;
				if (front && !fr && zs[k] > 0.0 && shadeSsrhY(a + d * t, zs[k], size, f) >= yFloor) {
					float wh = B / max(zs[k] + A, 1e-7), wr = B / max(zr + A, 1e-7);
					float stepW = abs(wr - B / max(zr - ds.z * inv2 + A, 1e-7));
					float thick = min(float(SHADE_SSRH_THICK), 0.25 * wh + 0.15) + 0.03 * wh + stepW * SHADE_SSR_THICK_K;
					float zp = zs[max(k - 1, 0)];
#if SHADE_SSR_BEHIND
					bool big = true;
#endif
#ifdef SHADE_SSRH_THIN
					float thin = shadeSsrhThin(wh, zp > 0.0 ? B / max(zp + A, 1e-7) : 1e9, stepW);
					if (wr - wh > thin && wh < SHADE_SSRH_THIN_W && shadeSsrhSmall(depth, a + d * t, dirO, wh, pxB, top, A, B)) {
						thick = thin;
#if SHADE_SSR_BEHIND
						big = false;
#endif
					}
#endif
					if (wr - wh < thick) {
						float tH = t;
						if (k > 0 && zp > 0.0 && abs(B / max(zp + A, 1e-7) - wh) < thick) {
							float dA = zr - ds.z * inv2 - zp, dB = zs[k] - zr;
							tH = t - inv2 * dB / max(dA + dB, 1e-12);
						}
						float3 sh = s0 + ds * tH;
						float2 uv = sh.xy * 0.5 + 0.5;
#ifdef SHADE_SSR_EDGE
						float off = abs(sh.x) - 1.0, offT = sh.y - 1.0;
						float fade = smoothstep(0.0, 0.07, uv.y) * mix(1.0, SHADE_SSR_SIDE_END, saturate(off / SHADE_SSR_SIDE) * saturate(off / SHADE_SSR_SIDE)) * (1.0 - smoothstep(0.0, SHADE_SSR_TOP, offT));
						fade *= mix(1.0, saturate((wh / max(wr, 1e-3) - 0.72) * 5.0), saturate(max(off, offT) * 20.0));
#if !SHADE_SSR_BEHIND
						fade *= 1.0 - smoothstep(0.6, 1.0, (wr - wh) / thick);
#endif
						uv.x = clamp(uv.x, 0.5 / size.x, 1.0 - 0.5 / size.x);
						uv.y = min(uv.y, 1.0 - 0.5 / size.y);
						if (!screenEnd) fade *= 1.0 - smoothstep(0.85, 1.0, wr / max(B / max(s0.z + ds.z + A, 1e-7), 1e-3));
#else
						float2 edge = smoothstep(0.0, 0.07, min(uv, 1.0 - uv));
						float fade = edge.x * edge.y * (1.0 - smoothstep(0.6, 1.0, (wr - wh) / thick));
						if (!screenEnd) fade *= 1.0 - smoothstep(0.75, 1.0, tH);
#endif
						return float4(uv, fade, tH);
					}
#if SHADE_SSR_BEHIND
					if (big && tBack < 0.0 && wh > wStart) tBack = t;
#endif
				}
				front = fr;
			}
		}
	}
#ifdef SHADE_SSRH_DEBUG
	if (budget <= 0) shadeSsrhDebug.z = 1.0;
#endif
#if SHADE_SSR_BEHIND
	if (tBack < 0.0) return float4(0.0, 0.0, 0.0, -1.0);
	float3 sh = s0 + ds * tBack;
	float2 uv = sh.xy * 0.5 + 0.5;
	float zh = depth.read(uint2(clamp(a + d * tBack, float2(0.0), top)));
	float wh = zh > 0.0 ? B / max(zh + A, 1e-7) : SHADE_WATER_SKY_W;
	float wr = B / max(sh.z + A, 1e-7);
	float off = abs(sh.x) - 1.0, offT = sh.y - 1.0;
	float bf = smoothstep(0.0, 0.07, uv.y) * mix(1.0, SHADE_SSR_SIDE_END, saturate(off / SHADE_SSR_SIDE) * saturate(off / SHADE_SSR_SIDE)) * (1.0 - smoothstep(0.0, SHADE_SSR_TOP, offT));
	bf *= mix(1.0, saturate((wh / max(wr, 1e-3) - 0.72) * 5.0), saturate(max(off, offT) * 20.0));
	if (!screenEnd) bf *= 1.0 - smoothstep(0.85, 1.0, wr / max(B / max(s0.z + ds.z + A, 1e-7), 1e-3));
	return float4(clamp(uv.x, 0.5 / size.x, 1.0 - 0.5 / size.x), min(uv.y, 1.0 - 0.5 / size.y), bf, tBack);
#else
	return float4(0.0, 0.0, 0.0, -1.0);
#endif
}

#ifdef SHADE_SSR_QUAD
static float4 shadeSsrTraceQuad(float3 s0, float3 ds, bool screenEnd, float yFloor, int c, constant ShadeFrame &f, depth2d<float> depth, texture2d<float> pyr) {
	float2 tex = float2(depth.get_width(), depth.get_height());
	float2 size = shadeWaterRenderSize(f, tex);
	float A = f.proj[2][2], B = f.proj[3][2];
	float2 a = (s0.xy * 0.5 + 0.5) * size, d = ds.xy * 0.5 * size;
	float2 top = size - 1.0;
	int n0 = clamp(int(ceil(length(d) * (1.0 / 128.0))), 1, SHADE_SSRH_N0);
	uint org = uint((int(tex.y) + 15) / 16);
	float inv0 = 1.0 / float(n0), inv1 = inv0 * 0.125, inv2 = inv1 * (1.0 / 11.0);
	float wStart = B / max(s0.z + A, 1e-7);
	float zFg = ds.z <= 0.0 ? (B / max(wStart - 0.15, 0.05) - A) : 2.0;
	uint mF = 0u, mB = 0u;
	for (int i = c; i < n0; i += 4) {
		float ta = float(i) * inv0;
		float za = s0.z + ds.z * ta, zb = za + ds.z * inv0;
		float2 r0 = shadeSsrhRange128(pyr, clamp(a + d * (ta + 0.5 * inv0), float2(0.0), top), org);
		if (min(za, zb) > r0.x || r0.x <= 0.0) mF |= 1u << uint(i);
		else if (max(za, zb) < r0.y) mB |= 1u << uint(i);
	}
	mF = shadeQuadOr(mF);
	mB = shadeQuadOr(mB);
	bool front = true;
	bool done = false;
#if SHADE_SSR_BEHIND
	float tBack = -1.0;
#endif
	float3 res = 0.0;
	int budget = SHADE_SSRH_BUDGET;
	for (int i = 0; i < n0 && !done && budget > 0; i++) {
		if (((mF >> uint(i)) & 1u) != 0u) { front = true; continue; }
		if (((mB >> uint(i)) & 1u) != 0u && !front) continue;
		float ta = float(i) * inv0;
		uint f1 = 0u, b1 = 0u;
		for (int j = c; j < 8; j += 4) {
			float t1 = ta + float(j) * inv1;
			float z1a = s0.z + ds.z * t1, z1b = z1a + ds.z * inv1;
			float2 r1 = shadeSsrhRange16(pyr, clamp(a + d * (t1 + 0.5 * inv1), float2(0.0), top));
			if (min(z1a, z1b) > r1.x || r1.x <= 0.0) f1 |= 1u << uint(j);
			else if (max(z1a, z1b) < r1.y) b1 |= 1u << uint(j);
		}
		f1 = shadeQuadOr(f1);
		b1 = shadeQuadOr(b1);
		for (int j = 0; j < 8 && !done && budget > 0; j++) {
			if (((f1 >> uint(j)) & 1u) != 0u) { front = true; continue; }
			if (((b1 >> uint(j)) & 1u) != 0u && !front) continue;
			budget--;
#ifdef SHADE_PRICE_NOFINE
			continue;
#endif
			float t1 = ta + float(j) * inv1;
			float zl[3];
			uint bh = 0u;
			for (int m = 0; m < 3; m++) {
				int k = 4 * m + c;
				float t = t1 + float(k) * inv2;
				zl[m] = depth.read(uint2(clamp(a + d * t, float2(0.0), top)));
				if (zl[m] > 0.0 && zl[m] <= zFg && s0.z + ds.z * t <= zl[m]) bh |= 1u << uint(k);
			}
			uint mb = shadeQuadOr(bh);
			uint cross = mb & ~((mb << 1u) | (front ? 0u : 1u)) & 0xfffu;
			while (cross != 0u && !done) {
				int k = int(ctz(cross));
				cross &= cross - 1u;
				float t = t1 + float(k) * inv2;
				float4 ev = float4(0.0);
				if ((k & 3) == c) {
					float zk = zl[k >> 2], zr = s0.z + ds.z * t;
					if (shadeSsrhY(a + d * t, zk, size, f) >= yFloor) {
						float wh = B / max(zk + A, 1e-7), wr = B / max(zr + A, 1e-7);
						float stepW = abs(wr - B / max(zr - ds.z * inv2 + A, 1e-7));
						float thick = min(float(SHADE_SSRH_THICK), 0.25 * wh + 0.15) + 0.03 * wh + stepW * SHADE_SSR_THICK_K;
#if SHADE_SSR_BEHIND
						bool big = true;
#endif
#ifdef SHADE_SSRH_THIN
						float thin = shadeSsrhThin(wh, wh, stepW);
						if (wr - wh > thin && wh < SHADE_SSRH_THIN_W && shadeSsrhSmall(depth, a + d * t, d / max(length(d), 1e-6), wh, 0.5 * size.y * abs(f.proj[1][1]), top, A, B)) {
							thick = thin;
#if SHADE_SSR_BEHIND
							big = false;
#endif
						}
#endif
						if (wr - wh < thick) {
							float tH = t;
							if (k > 0) {
								float zp = depth.read(uint2(clamp(a + d * (t - inv2), float2(0.0), top)));
								if (zp > 0.0 && abs(B / max(zp + A, 1e-7) - wh) < thick) {
									float dA = zr - ds.z * inv2 - zp, dB = zk - zr;
									tH = t - inv2 * saturate(dB / max(dA + dB, 1e-12));
								}
							}
							float3 sh = s0 + ds * tH;
							float2 uv = sh.xy * 0.5 + 0.5;
							float off = abs(sh.x) - 1.0, offT = sh.y - 1.0;
							float fade = smoothstep(0.0, 0.07, uv.y) * mix(1.0, SHADE_SSR_SIDE_END, saturate(off / SHADE_SSR_SIDE) * saturate(off / SHADE_SSR_SIDE)) * (1.0 - smoothstep(0.0, SHADE_SSR_TOP, offT));
							fade *= mix(1.0, saturate((wh / max(wr, 1e-3) - 0.72) * 5.0), saturate(max(off, offT) * 20.0));
#if !SHADE_SSR_BEHIND
							fade *= 1.0 - smoothstep(0.6, 1.0, (wr - wh) / thick);
#endif
							if (!screenEnd) fade *= 1.0 - smoothstep(0.85, 1.0, wr / max(B / max(s0.z + ds.z + A, 1e-7), 1e-3));
							ev = float4(clamp(uv.x, 0.5 / size.x, 1.0 - 0.5 / size.x), min(uv.y, 1.0 - 0.5 / size.y), fade, 1.0);
						}
#if SHADE_SSR_BEHIND
						else if (big && wh > wStart) ev.w = 2.0;
#endif
					}
				}
				ev = shadeQuadSum(ev);
				if (ev.w > 0.5 && ev.w < 1.5) {
					res = ev.xyz;
					done = true;
				}
#if SHADE_SSR_BEHIND
				else if (ev.w > 1.5 && tBack < 0.0) tBack = t;
#endif
			}
			front = ((mb >> 11u) & 1u) == 0u;
		}
	}
	if (done) return float4(res, 1.0);
#if SHADE_SSR_BEHIND
	if (tBack < 0.0) return float4(0.0, 0.0, 0.0, -1.0);
	float3 sh = s0 + ds * tBack;
	float2 uv = sh.xy * 0.5 + 0.5;
	float zh = depth.read(uint2(clamp(a + d * tBack, float2(0.0), top)));
	float wh = zh > 0.0 ? B / max(zh + A, 1e-7) : SHADE_WATER_SKY_W;
	float wr = B / max(sh.z + A, 1e-7);
	float off = abs(sh.x) - 1.0, offT = sh.y - 1.0;
	float bf = smoothstep(0.0, 0.07, uv.y) * mix(1.0, SHADE_SSR_SIDE_END, saturate(off / SHADE_SSR_SIDE) * saturate(off / SHADE_SSR_SIDE)) * (1.0 - smoothstep(0.0, SHADE_SSR_TOP, offT));
	bf *= mix(1.0, saturate((wh / max(wr, 1e-3) - 0.72) * 5.0), saturate(max(off, offT) * 20.0));
	if (!screenEnd) bf *= 1.0 - smoothstep(0.85, 1.0, wr / max(B / max(s0.z + ds.z + A, 1e-7), 1e-3));
	return float4(clamp(uv.x, 0.5 / size.x, 1.0 - 0.5 / size.x), min(uv.y, 1.0 - 0.5 / size.y), bf, 11.0);
#else
	return float4(0.0, 0.0, 0.0, -1.0);
#endif
}

#if defined(SHADE_SSRH_OWN) && defined(SHADE_SSRH_THIN)
static inline float4 shadeSsrhPast(float4 hit, float3 so, float3 dso, bool screenEnd, float yFloor, constant ShadeFrame &f, depth2d<float> depth) {
	float2 tex = float2(depth.get_width(), depth.get_height());
	float2 size = shadeWaterRenderSize(f, tex);
	float A = f.proj[2][2], B = f.proj[3][2];
	float2 ao = (so.xy * 0.5 + 0.5) * size, dox = dso.xy * 0.5 * size;
	float2 top = size - 1.0;
	float len = length(dox);
	if (len < 1.0) return hit;
	float2 dir = dox / len;
	float pxB = 0.5 * size.y * abs(f.proj[1][1]);
	float z0 = depth.read(uint2(clamp(ao + dox * hit.x, float2(0.0), top)));
	if (z0 <= 0.0) return hit;
	float w0 = B / max(z0 + A, 1e-7);
	if (w0 >= SHADE_SSRH_THIN_W || !shadeSsrhSmall(depth, ao + dox * hit.x, dir, w0, pxB, top, A, B)) return hit;
	if (hit.w > 5.0) return float4(0.0, 0.0, 0.0, -1.0);
	float wStart = B / max(so.z + A, 1e-7);
	float zFg = dso.z <= 0.0 ? (B / max(wStart - 0.15, 0.05) - A) : 2.0;
	bool front = false;
	float t = hit.x, st = 8.0 / len;
	for (int i = 0; i < 32; i++) {
		float tp = t;
		t += st;
		st *= 1.12;
		if (t >= 1.0) break;
		float zk = depth.read(uint2(clamp(ao + dox * t, float2(0.0), top)));
		bool bk = zk > 0.0 && zk <= zFg && so.z + dso.z * t <= zk;
		if (bk && front) {
			float lo = tp, hi = t;
			for (int m = 0; m < 2; m++) {
				float tm = 0.5 * (lo + hi);
				float zm = depth.read(uint2(clamp(ao + dox * tm, float2(0.0), top)));
				if (zm > 0.0 && zm <= zFg && so.z + dso.z * tm <= zm) { hi = tm; zk = zm; }
				else lo = tm;
			}
			float zr = so.z + dso.z * hi;
			float wh = B / max(zk + A, 1e-7), wr = B / max(zr + A, 1e-7);
			float stepW = abs(wr - B / max(so.z + dso.z * lo + A, 1e-7));
			float thick = min(float(SHADE_SSRH_THICK), 0.25 * wh + 0.15) + 0.03 * wh + stepW * SHADE_SSR_THICK_K;
			if (shadeSsrhY(ao + dox * hi, zk, size, f) >= yFloor && wr - wh < thick
			    && !(wh < SHADE_SSRH_THIN_W && wr - wh > shadeSsrhThin(wh, wh, stepW) && shadeSsrhSmall(depth, ao + dox * hi, dir, wh, pxB, top, A, B))) {
				float3 sh = so + dso * hi;
				float off = abs(sh.x) - 1.0, offT = sh.y - 1.0;
				float fade = smoothstep(0.0, 0.07, sh.y * 0.5 + 0.5) * mix(1.0, SHADE_SSR_SIDE_END, saturate(off / SHADE_SSR_SIDE) * saturate(off / SHADE_SSR_SIDE)) * (1.0 - smoothstep(0.0, SHADE_SSR_TOP, offT));
				fade *= mix(1.0, saturate((wh / max(wr, 1e-3) - 0.72) * 5.0), saturate(max(off, offT) * 20.0));
#if !SHADE_SSR_BEHIND
				fade *= 1.0 - smoothstep(0.6, 1.0, (wr - wh) / thick);
#endif
				if (!screenEnd) fade *= 1.0 - smoothstep(0.85, 1.0, wr / max(B / max(so.z + dso.z + A, 1e-7), 1e-3));
				return float4(hi, fade, 0.0, 1.0);
			}
		}
		front = !bk;
	}
	return float4(0.0, 0.0, 0.0, -1.0);
}
#endif

#ifdef SHADE_SSRH_OWN
static float4 shadeSsrTraceQuadOwn(float3 s0, float3 ds, float3 so, float3 dso, bool ownOk, bool screenEnd, float yFloor, int c, constant ShadeFrame &f,
                                   depth2d<float> depth, texture2d<float> pyr, bool devL0 = false) {
	float2 tex = float2(depth.get_width(), depth.get_height());
	float2 size = shadeWaterRenderSize(f, tex);
	float A = f.proj[2][2], B = f.proj[3][2];
	float2 a = (s0.xy * 0.5 + 0.5) * size, d = ds.xy * 0.5 * size;
	float2 ao = (so.xy * 0.5 + 0.5) * size, dox = dso.xy * 0.5 * size;
	float2 top = size - 1.0;
	float z0Lo = shadeQuadMin(ownOk ? so.z : s0.z), z0Hi = shadeQuadMax(ownOk ? so.z : s0.z);
	float dzLo = shadeQuadMin(ownOk ? so.z + dso.z : s0.z + ds.z) - z0Lo;
	float dzHi = shadeQuadMax(ownOk ? so.z + dso.z : s0.z + ds.z) - z0Hi;
	float2 p1Own = ownOk ? (ao + dox) : (a + d);
	float2 p1Lo = float2(shadeQuadMin(p1Own.x), shadeQuadMin(p1Own.y));
	float2 p1Hi = float2(shadeQuadMax(p1Own.x), shadeQuadMax(p1Own.y));
	float2 p1Mid = (p1Lo + p1Hi) * 0.5;
	float spread1 = max(p1Hi.x - p1Lo.x, p1Hi.y - p1Lo.y);
	float maxLen = shadeQuadMax(max(length(d), ownOk ? length(dox) : 0.0));
	int n0 = clamp(int(ceil(maxLen * (1.0 / 128.0))), 1, SHADE_SSRH_N0);
	uint org = uint((int(tex.y) + 15) / 16);
	float inv0 = 1.0 / float(n0), inv1 = inv0 * 0.125, inv2 = inv1 * 0.125;
	float wStart = B / max(so.z + A, 1e-7);
	float zFg = dso.z <= 0.0 ? (B / max(wStart - 0.15, 0.05) - A) : 2.0;
	uint mF = 0u, mB = 0u;
	for (int i = c; i < n0; i += 4) {
		float ta = float(i) * inv0, tm = ta + 0.5 * inv0;
		float sp = spread1 * tm;
		if (sp > 256.0) continue;
		float zaLo = z0Lo + dzLo * ta, zbLo = zaLo + dzLo * inv0;
		float zaHi = z0Hi + dzHi * ta, zbHi = zaHi + dzHi * inv0;
		float2 r0;
		if (sp <= 128.0) {
			r0 = shadeSsrhRange128(pyr, clamp(mix(a, p1Mid, tm), float2(0.0), top), org);
		} else {
			float2 r0a = shadeSsrhRange128(pyr, clamp(mix(a, p1Lo, tm), float2(0.0), top), org);
			float2 r0b = shadeSsrhRange128(pyr, clamp(mix(a, p1Hi, tm), float2(0.0), top), org);
			r0 = float2(max(r0a.x, r0b.x), min(r0a.y, r0b.y));
		}
		if (min(zaLo, zbLo) > r0.x || r0.x <= 0.0) mF |= 1u << uint(i);
		else if (max(zaHi, zbHi) < r0.y) mB |= 1u << uint(i);
	}
	mF = shadeQuadOr(mF);
	mB = shadeQuadOr(mB);
#ifdef SHADE_PRICE_NOL1
	return float4(0.0, 0.0, 0.0, -1.0);
#endif
	if (devL0) return float4(0.0, 0.0, 0.0, -1.0);
	uint all0 = n0 >= 32 ? ~0u : ((1u << uint(n0)) - 1u);
	if (mF == all0) return float4(0.0, 0.0, 0.0, -1.0);
	bool front = true;
	bool done = !ownOk;
	bool all = false;
#if SHADE_SSR_BEHIND
	float tBack = -1.0;
#endif
	float3 res = 0.0;
	int budget = SHADE_SSRH_BUDGET;
	for (int i = 0; i < n0 && !all && budget > 0; i++) {
		if (((mF >> uint(i)) & 1u) != 0u) { front = true; continue; }
		if (((mB >> uint(i)) & 1u) != 0u && shadeQuadOr(uint(front && !done)) == 0u) continue;
		float ta = float(i) * inv0;
		bool perLaneL1 = spread1 * (ta + inv0) > 16.0;
		uint f1 = 0u, b1 = 0u;
		if (!perLaneL1) {
			for (int j = c; j < 8; j += 4) {
				float t1 = ta + float(j) * inv1, tm1 = t1 + 0.5 * inv1;
				float z1aLo = z0Lo + dzLo * t1, z1bLo = z1aLo + dzLo * inv1;
				float z1aHi = z0Hi + dzHi * t1, z1bHi = z1aHi + dzHi * inv1;
				float2 r1 = shadeSsrhRange16(pyr, clamp(mix(a, p1Mid, tm1), float2(0.0), top));
				if (min(z1aLo, z1bLo) > r1.x || r1.x <= 0.0) f1 |= 1u << uint(j);
				else if (max(z1aHi, z1bHi) < r1.y) b1 |= 1u << uint(j);
			}
			f1 = shadeQuadOr(f1);
			b1 = shadeQuadOr(b1);
			if (f1 == 0xffu) { front = true; continue; }
		} else if (!done) {
			float z1a = so.z + dso.z * ta, dz1 = dso.z * inv1;
			float2 q0 = shadeSsrhRange16(pyr, clamp(ao + dox * (ta + 0.5 * inv1), float2(0.0), top));
			float2 q1 = shadeSsrhRange16(pyr, clamp(ao + dox * (ta + 1.5 * inv1), float2(0.0), top));
			float2 q2 = shadeSsrhRange16(pyr, clamp(ao + dox * (ta + 2.5 * inv1), float2(0.0), top));
			float2 q3 = shadeSsrhRange16(pyr, clamp(ao + dox * (ta + 3.5 * inv1), float2(0.0), top));
			float z1b = z1a + dz1;
			if (min(z1a, z1b) > q0.x || q0.x <= 0.0) f1 |= 1u; else if (max(z1a, z1b) < q0.y) b1 |= 1u;
			z1a = z1b; z1b += dz1;
			if (min(z1a, z1b) > q1.x || q1.x <= 0.0) f1 |= 2u; else if (max(z1a, z1b) < q1.y) b1 |= 2u;
			z1a = z1b; z1b += dz1;
			if (min(z1a, z1b) > q2.x || q2.x <= 0.0) f1 |= 4u; else if (max(z1a, z1b) < q2.y) b1 |= 4u;
			z1a = z1b; z1b += dz1;
			if (min(z1a, z1b) > q3.x || q3.x <= 0.0) f1 |= 8u; else if (max(z1a, z1b) < q3.y) b1 |= 8u;
			float2 q4 = shadeSsrhRange16(pyr, clamp(ao + dox * (ta + 4.5 * inv1), float2(0.0), top));
			float2 q5 = shadeSsrhRange16(pyr, clamp(ao + dox * (ta + 5.5 * inv1), float2(0.0), top));
			float2 q6 = shadeSsrhRange16(pyr, clamp(ao + dox * (ta + 6.5 * inv1), float2(0.0), top));
			float2 q7 = shadeSsrhRange16(pyr, clamp(ao + dox * (ta + 7.5 * inv1), float2(0.0), top));
			z1a = z1b; z1b += dz1;
			if (min(z1a, z1b) > q4.x || q4.x <= 0.0) f1 |= 16u; else if (max(z1a, z1b) < q4.y) b1 |= 16u;
			z1a = z1b; z1b += dz1;
			if (min(z1a, z1b) > q5.x || q5.x <= 0.0) f1 |= 32u; else if (max(z1a, z1b) < q5.y) b1 |= 32u;
			z1a = z1b; z1b += dz1;
			if (min(z1a, z1b) > q6.x || q6.x <= 0.0) f1 |= 64u; else if (max(z1a, z1b) < q6.y) b1 |= 64u;
			z1a = z1b; z1b += dz1;
			if (min(z1a, z1b) > q7.x || q7.x <= 0.0) f1 |= 128u; else if (max(z1a, z1b) < q7.y) b1 |= 128u;
		} else {
			f1 = 0xffu;
		}
		if (perLaneL1 && shadeQuadOr(uint(!done && f1 != 0xffu)) == 0u) { front = true; continue; }
		for (int j = 0; j < 8 && !all && budget > 0; j++) {
			bool laneOpen;
			if (!perLaneL1) {
				if (((f1 >> uint(j)) & 1u) != 0u) { front = true; continue; }
				if (((b1 >> uint(j)) & 1u) != 0u && shadeQuadOr(uint(front && !done)) == 0u) continue;
				laneOpen = !done;
			} else {
				bool lF = ((f1 >> uint(j)) & 1u) != 0u;
				bool lB = ((b1 >> uint(j)) & 1u) != 0u;
				if (lF) front = true;
				laneOpen = !done && !lF && (!lB || front);
				if (shadeQuadOr(uint(laneOpen)) == 0u) continue;
			}
			budget--;
#ifdef SHADE_PRICE_NOFINE
			if (false) {
#else
			if (laneOpen) {
#endif
				float t1 = ta + float(j) * inv1;
				float dt0 = t1 + 0.5 * inv2;
				float zr0 = so.z + dso.z * dt0, dzr = dso.z * inv2;
				float z0 = depth.read(uint2(clamp(ao + dox * dt0, float2(0.0), top)));
				float z1 = depth.read(uint2(clamp(ao + dox * (dt0 + inv2), float2(0.0), top)));
				float z2 = depth.read(uint2(clamp(ao + dox * (dt0 + 2.0 * inv2), float2(0.0), top)));
				float z3 = depth.read(uint2(clamp(ao + dox * (dt0 + 3.0 * inv2), float2(0.0), top)));
				uint bh = uint(z0 > 0.0 && z0 <= zFg && zr0 <= z0)
				        | (uint(z1 > 0.0 && z1 <= zFg && zr0 + dzr <= z1) << 1u)
				        | (uint(z2 > 0.0 && z2 <= zFg && zr0 + 2.0 * dzr <= z2) << 2u)
				        | (uint(z3 > 0.0 && z3 <= zFg && zr0 + 3.0 * dzr <= z3) << 3u);
				float z4 = depth.read(uint2(clamp(ao + dox * (dt0 + 4.0 * inv2), float2(0.0), top)));
				float z5 = depth.read(uint2(clamp(ao + dox * (dt0 + 5.0 * inv2), float2(0.0), top)));
				float z6 = depth.read(uint2(clamp(ao + dox * (dt0 + 6.0 * inv2), float2(0.0), top)));
				float z7 = depth.read(uint2(clamp(ao + dox * (dt0 + 7.0 * inv2), float2(0.0), top)));
				bh |= (uint(z4 > 0.0 && z4 <= zFg && zr0 + 4.0 * dzr <= z4) << 4u)
				    | (uint(z5 > 0.0 && z5 <= zFg && zr0 + 5.0 * dzr <= z5) << 5u)
				    | (uint(z6 > 0.0 && z6 <= zFg && zr0 + 6.0 * dzr <= z6) << 6u)
				    | (uint(z7 > 0.0 && z7 <= zFg && zr0 + 7.0 * dzr <= z7) << 7u);
				uint cross = bh & ~((bh << 1u) | (front ? 0u : 1u)) & 0xffu;
#ifdef SHADE_PRICE_NOCROSS
				cross = 0u;
#endif
				while (cross != 0u) {
					int k = int(ctz(cross));
					cross &= cross - 1u;
					float t = dt0 + float(k) * inv2;
					float zr = so.z + dso.z * t;
					float zk = depth.read(uint2(clamp(ao + dox * t, float2(0.0), top)));
					if (shadeSsrhY(ao + dox * t, zk, size, f) < yFloor) continue;
					float wh = B / max(zk + A, 1e-7), wr = B / max(zr + A, 1e-7);
					float stepW = abs(wr - B / max(zr - dzr + A, 1e-7));
					float thick = min(float(SHADE_SSRH_THICK), 0.25 * wh + 0.15) + 0.03 * wh + stepW * SHADE_SSR_THICK_K;
					float zp = k > 0 ? depth.read(uint2(clamp(ao + dox * (t - inv2), float2(0.0), top))) : zk;
					if (wr - wh < thick) {
						float tH = t;
#ifdef SHADE_SSRH_THIN
						bool sus = wh < SHADE_SSRH_THIN_W && wr - wh > shadeSsrhThin(wh, zp > 0.0 ? B / max(zp + A, 1e-7) : 1e9, stepW);
#else
						bool sus = false;
#endif
						if (!sus && k > 0 && zp > 0.0 && abs(B / max(zp + A, 1e-7) - wh) < thick) {
							float dA = zr - dzr - zp, dB = zk - zr;
							tH = t - inv2 * saturate(dB / max(dA + dB, 1e-12));
						}
						float3 sh = so + dso * tH;
						float off = abs(sh.x) - 1.0, offT = sh.y - 1.0;
						float fade = smoothstep(0.0, 0.07, sh.y * 0.5 + 0.5) * mix(1.0, SHADE_SSR_SIDE_END, saturate(off / SHADE_SSR_SIDE) * saturate(off / SHADE_SSR_SIDE)) * (1.0 - smoothstep(0.0, SHADE_SSR_TOP, offT));
						fade *= mix(1.0, saturate((wh / max(wr, 1e-3) - 0.72) * 5.0), saturate(max(off, offT) * 20.0));
#if !SHADE_SSR_BEHIND
						fade *= 1.0 - smoothstep(0.6, 1.0, (wr - wh) / thick);
#endif
						if (!screenEnd) fade *= 1.0 - smoothstep(0.85, 1.0, wr / max(B / max(so.z + dso.z + A, 1e-7), 1e-3));
						res = float3(tH, fade, float(sus));
						done = true;
						break;
					}
#if SHADE_SSR_BEHIND
					if (tBack < 0.0 && wh > wStart) tBack = t;
#endif
				}
				front = ((bh >> 7u) & 1u) == 0u;
			}
			all = shadeQuadOr(uint(!done)) == 0u;
		}
	}
	if (done && ownOk) return float4(res, 1.0);
#if SHADE_SSR_BEHIND
	if (tBack < 0.0) return float4(0.0, 0.0, 0.0, -1.0);
	float3 sh = so + dso * tBack;
	float zh = depth.read(uint2(clamp(ao + dox * tBack, float2(0.0), top)));
	float wh = zh > 0.0 ? B / max(zh + A, 1e-7) : SHADE_WATER_SKY_W;
	float wr = B / max(sh.z + A, 1e-7);
	float off = abs(sh.x) - 1.0, offT = sh.y - 1.0;
	float bf = smoothstep(0.0, 0.07, sh.y * 0.5 + 0.5) * mix(1.0, SHADE_SSR_SIDE_END, saturate(off / SHADE_SSR_SIDE) * saturate(off / SHADE_SSR_SIDE)) * (1.0 - smoothstep(0.0, SHADE_SSR_TOP, offT));
	bf *= mix(1.0, saturate((wh / max(wr, 1e-3) - 0.72) * 5.0), saturate(max(off, offT) * 20.0));
	if (!screenEnd) bf *= 1.0 - smoothstep(0.85, 1.0, wr / max(B / max(so.z + dso.z + A, 1e-7), 1e-3));
	return float4(tBack, bf, float(wh < SHADE_SSRH_THIN_W), 11.0);
#else
	return float4(0.0, 0.0, 0.0, -1.0);
#endif
}
#endif
#endif
#endif

static inline float3 shadeWaterHazed(float3 c, float3 p, float3 o, constant ShadeFrame &f, constant ShadeLook *L) {
	float3 s = p - o;
	if (L == nullptr || !shadeFeature(*L, SHADE_FEATURE_HAZE) || f.flags.x != SHADE_DIM_OVERWORLD || f.fogColor.a >= 0.5 || dot(s, s) <= 4.0) return c;
	float3 T;
	float3 S = shadeHazeInscatterFrom(s, f.cameraBlock.y + f.cameraFract.y + o.y, f, *L, 1.0, T);
	return c * T + S;
}

static inline float3 shadeWaterPrevTaps(texture2d<half> prev, float2 uvp, float2 fx, float2 fy, bool wide,
                                        constant ShadeLook *L = nullptr, constant ShadeResources *R = nullptr) {
	if (!wide) return float3(prev.sample(shadeWaterLinear, uvp).rgb);
	float2 a = 0.375 * fx + 0.125 * fy, b = 0.125 * fx - 0.375 * fy;
	if (L != nullptr && R != nullptr && L->ssr.y > 0.5) {
		constexpr sampler nearest(filter::nearest, address::clamp_to_edge);
		float2 p0 = uvp + a, p1 = uvp - a, p2 = uvp + b, p3 = uvp - b;
		float d0 = float(R->prevDepth.sample(nearest, uvp).r);
		float d1 = float(R->prevDepth.sample(nearest, p0).r);
		float d2 = float(R->prevDepth.sample(nearest, p1).r);
		float d3 = float(R->prevDepth.sample(nearest, p2).r);
		float d4 = float(R->prevDepth.sample(nearest, p3).r);
		bool sky0 = d0 > 60000.0;
		float tol = 0.15 * d0 + 1.5;
		bool ok0 = sky0 ? (d1 > 60000.0) : (d1 < 60000.0 && abs(d1 - d0) < tol);
		bool ok1 = sky0 ? (d2 > 60000.0) : (d2 < 60000.0 && abs(d2 - d0) < tol);
		bool ok2 = sky0 ? (d3 > 60000.0) : (d3 < 60000.0 && abs(d3 - d0) < tol);
		bool ok3 = sky0 ? (d4 > 60000.0) : (d4 < 60000.0 && abs(d4 - d0) < tol);
		if (ok0 && ok1 && ok2 && ok3) {
			half3 c = prev.sample(shadeWaterLinear, p0).rgb + prev.sample(shadeWaterLinear, p1).rgb
				+ prev.sample(shadeWaterLinear, p2).rgb + prev.sample(shadeWaterLinear, p3).rgb;
			return float3(c) * 0.25;
		}
		half3 acc = 0.0h;
		half wsum = 0.0h;
		if (ok0) { acc += prev.sample(shadeWaterLinear, p0).rgb; wsum += 1.0h; }
		if (ok1) { acc += prev.sample(shadeWaterLinear, p1).rgb; wsum += 1.0h; }
		if (ok2) { acc += prev.sample(shadeWaterLinear, p2).rgb; wsum += 1.0h; }
		if (ok3) { acc += prev.sample(shadeWaterLinear, p3).rgb; wsum += 1.0h; }
		if (wsum > 0.5h) return float3(acc / wsum);
		return float3(prev.sample(shadeWaterLinear, uvp).rgb);
	}
	half3 c = prev.sample(shadeWaterLinear, uvp + a).rgb + prev.sample(shadeWaterLinear, uvp - a).rgb
		+ prev.sample(shadeWaterLinear, uvp + b).rgb + prev.sample(shadeWaterLinear, uvp - b).rgb;
	return float3(c) * 0.25;
}

static inline float3 shadeWaterHitColorCore(float2 uv, float3 o, float exposure, float prevExposure, constant ShadeFrame &f, constant ShadeLook *L, texture2d<half> scene,
                                 depth2d<float> depth, texture2d<half> prev, float2 fx = float2(0.0), float2 fy = float2(0.0), bool wide = false,
                                 bool known = false, float3 pwKnown = float3(0.0), constant ShadeResources *R = nullptr) {
	float2 tex = float2(depth.get_width(), depth.get_height());
	float2 size = shadeWaterRenderSize(f, tex);
	if (prevExposure > 0.0) {
		float z = 1.0;
		float3 pw = pwKnown;
		if (!known) {
			z = depth.read(uint2(clamp(uv * size, float2(0.0), size - 1.0)));
			float4 wp = f.invViewProj * float4(uv * 2.0 - 1.0, z, 1.0);
			pw = wp.xyz / wp.w;
		}
		float4 pc = (L != nullptr ? L->prevViewProjNoJitter : f.prevViewProj) * float4(pw, 1.0);
		float2 uvp = pc.xy / pc.w * 0.5 + 0.5;
#ifdef SHADE_WATER_EDGE_REFL
		float e = pc.w > 0.0 ? saturate(1.0 + min(min(uvp.x, 1.0 - uvp.x), min(uvp.y, 1.0 - uvp.y)) / 0.02) : 0.0;
		float3 cp = e > 0.0 ? shadeWaterPrevTaps(prev, uvp, fx, fy, wide, L, R) / prevExposure : float3(0.0);
		if (e < 1.0) {
			float3 cs = shadeWaterSceneRadiance(scene.sample(shadeWaterLinear, uv * size / tex).rgb, exposure);
			cp = mix(cs, cp, e);
		}
		return z > 0.0 ? shadeWaterHazed(cp, pw, o, f, L) : cp;
#else
		if (pc.w > 0.0 && all(uvp > 0.0) && all(uvp < 1.0)) {
			float3 cp = shadeWaterPrevTaps(prev, uvp, fx, fy, wide, L, R) / prevExposure;
			return z > 0.0 ? shadeWaterHazed(cp, pw, o, f, L) : cp;
		}
#endif
	}
	return shadeWaterSceneRadiance(scene.sample(shadeWaterLinear, uv * size / tex).rgb, exposure);
}
static SHADE_COLD float3 shadeWaterHitColor(float2 uv, float3 o, float exposure, float prevExposure, constant ShadeFrame &f, constant ShadeLook *L, texture2d<half> scene,
                                 depth2d<float> depth, texture2d<half> prev) {
	return shadeWaterHitColorCore(uv, o, exposure, prevExposure, f, L, scene, depth, prev);
}

static inline float3 shadeWaterSkySeen(float3 sky, float2 uv, float wgt, float3 rs, float3 o, float prevExposure, bool volumetricClouds, constant ShadeFrame &f,
                                 constant ShadeLook *L, texture2d<half> lut, sampler lutS, depth2d<float> depth, texture2d<half> prev) {
	if (wgt > 0.0) {
		float2 size = shadeWaterRenderSize(f, float2(depth.get_width(), depth.get_height()));
		float z = depth.read(uint2(clamp(uv * size, float2(0.0), size - 1.0)));
		float3 pw = float3(0.0);
		if (z > 0.0) {
			float4 h = f.invViewProj * float4(uv * 2.0 - 1.0, z, 1.0);
			pw = h.xyz / h.w;
			bool cloud = !volumetricClouds && pw.y + f.cameraBlock.y + f.cameraFract.y > 150.0;
			if (!cloud) wgt *= smoothstep(160.0, 320.0, shadeLinearW(z, f));
		}
		if (wgt > 0.0) {
			float4 pc = (L != nullptr ? L->prevViewProjNoJitter : f.prevViewProj) * float4(rs, 0.0);
			float2 uvp = pc.xy / max(pc.w, 1e-4) * 0.5 + 0.5;
			float3 s = float3(prev.sample(shadeWaterLinear, saturate(uvp)).rgb) / prevExposure;
			if (z > 0.0) {
				s = shadeWaterHazed(s, pw, o, f, L);
			} else if (rs.y > 0.02 && !volumetricClouds) {
				float3 plain = shadeSkyLookup(rs, lut, lutS, f);
				float ls = shadeLuma(plain);
				float cloudy = saturate(abs(shadeLuma(s) - ls) / max(ls, 1e-5) * 4.0);
				if (cloudy > 0.0) {
					float tc = min((192.5 - f.cameraBlock.y - f.cameraFract.y) / rs.y, 640.0);
					if (tc > 2.0) s = mix(s, shadeWaterHazed(s, rs * tc, float3(0.0), f, L), cloudy);
				}
			}
			sky = mix(sky, s, wgt);
		}
	}
	return sky;
}

static float3 shadeWaterSkyRefl(float3 r, float3 rs, float3 o, float prevExposure, constant ShadeFrame &f, constant ShadeLook *L, constant ShadeResources *R,
                                texture2d<half> lut, sampler lutS, depth2d<float> depth, texture2d<half> prev, float seenK = 1.0, bool haveC = false, float4 cIn = float4(0.0)) {
	bool volumetricClouds = L != nullptr && R != nullptr && L->clouds0.w > 0.5;
#ifdef SHADE_WATER_EDGE_REFL
	bool domeSides = volumetricClouds && L->clouds1.x > 0.5;
	float3 rd = rs;
#else
	float3 rd = r;
#endif
	float4 c = haveC ? cIn : (f.viewProj * float4(rs, 0.0));
	float2 uv = c.w > 1e-4 ? c.xy / c.w * 0.5 + 0.5 : float2(-1.0);
	float3 scr = float3(0.0);
	float wgt = 0.0;
	if (prevExposure > 0.0 && c.w > 1e-4 && seenK > 0.0) {
		float2 uvs = uv;
#ifdef SHADE_SSR_EDGE
		wgt = saturate(min(uvs.y, 1.0 - uvs.y) * 12.0) * (1.0 - 0.5 * smoothstep(0.0, 0.5, abs(uvs.x - 0.5) - 0.5));
#ifdef SHADE_WATER_EDGE_REFL
		if (domeSides) wgt = saturate(min(uvs.x, 1.0 - uvs.x) * 8.0) * saturate(min(uvs.y, 1.0 - uvs.y) * 8.0);
#endif
		uvs.x = saturate(uvs.x);
#else
		float2 edge = saturate(min(uvs, 1.0 - uvs) * 12.0);
		wgt = edge.x * edge.y;
#endif
		wgt *= seenK;
		if (wgt > 0.0) {
			float2 size = shadeWaterRenderSize(f, float2(depth.get_width(), depth.get_height()));
			float z = depth.read(uint2(clamp(uvs * size, float2(0.0), size - 1.0)));
			float3 pw = float3(0.0);
			bool needPw = false;
			if (z > 0.0) {
				if (!volumetricClouds) {
					float4 h = f.invViewProj * float4(uvs * 2.0 - 1.0, z, 1.0);
					pw = h.xyz / h.w;
					if (pw.y + f.cameraBlock.y + f.cameraFract.y <= 150.0) wgt *= smoothstep(160.0, 320.0, shadeLinearW(z, f));
				} else {
					wgt *= smoothstep(160.0, 320.0, shadeLinearW(z, f));
					needPw = wgt > 0.0;
				}
			}
			if (wgt > 0.0) {
				float4 pc = (L != nullptr ? L->prevViewProjNoJitter : f.prevViewProj) * float4(rs, 0.0);
				float2 uvp = pc.xy / max(pc.w, 1e-4) * 0.5 + 0.5;
				scr = float3(prev.sample(shadeWaterLinear, saturate(uvp)).rgb) / prevExposure;
				if (z > 0.0) {
					if (needPw) {
						float4 h = f.invViewProj * float4(uvs * 2.0 - 1.0, z, 1.0);
						pw = h.xyz / h.w;
					}
					scr = shadeWaterHazed(scr, pw, o, f, L);
				} else if (rs.y > 0.02 && !volumetricClouds) {
					float3 plain = shadeSkyLookup(rs, lut, lutS, f);
					float ls = shadeLuma(plain);
					float cloudy = saturate(abs(shadeLuma(scr) - ls) / max(ls, 1e-5) * 4.0);
					if (cloudy > 0.0) {
						float tc = min((192.5 - f.cameraBlock.y - f.cameraFract.y) / rs.y, 640.0);
						if (tc > 2.0) scr = mix(scr, shadeWaterHazed(scr, rs * tc, float3(0.0), f, L), cloudy);
					}
				}
			}
		}
	}
	if (wgt >= 0.999) return scr;
	float3 sky = shadeSkyLookup(r, lut, lutS, f);
#ifdef SHADE_DIMS_AURORA_TEX
	if (L != nullptr && R != nullptr && shadeDimsBit(*L, SHADE_DIMS_AURORA_TEX) && rd.y > 0.02 && c.w > 1e-4) {
		float aEdge = smoothstep(0.0, 0.06, min(min(uv.x, 1.0 - uv.x), min(uv.y, 1.0 - uv.y)));
		if (aEdge > 0.0) sky += float3(R->aurora.sample(shadeWaterLinear, saturate(uv), level(0.0)).rgb) * aEdge;
	}
#endif
	if (volumetricClouds) {
		float4 cd = shadeCloudsDome(rd, *L, R->cloudDome);
		sky = sky * cd.a + cd.rgb;
	}
	return wgt > 0.0 ? mix(sky, scr, wgt) : sky;
}

#ifdef SHADE_WATER_PANO
#define SHADE_PANO_W 2048
#define SHADE_PANO_H 512
static inline float2 shadePanoUv(float3 d) {
	float az = atan2(d.z, d.x) * 0.15915494;
	float sy = d.y >= 0.0 ? sqrt(d.y) : -sqrt(-d.y);
	return float2(az < 0.0 ? az + 1.0 : az, saturate((sy + 0.5) * (1.0 / 1.5)));
}
static inline float3 shadePanoDir(float2 uv) {
	float sy = uv.y * 1.5 - 0.5;
	float y = sy * abs(sy);
	float rh = sqrt(max(1.0 - y * y, 0.0));
	float az = uv.x * 6.2831853;
	return float3(cos(az) * rh, y, sin(az) * rh);
}

struct ShadePanoParams {
	float4 move;
	float4 k;
};
#define SHADE_PANO_SCALE 8.0
fragment half4 shade_water_pano_fs(float4 pos [[position]], texture2d<half> was [[texture(0)]], constant ShadePanoParams &u [[buffer(0)]],
                                   constant ShadeLook &L [[buffer(17)]], constant ShadeGpu &g [[buffer(18)]], constant ShadeResources &sr [[buffer(19)]]) {
	constexpr sampler wrapU(filter::linear, s_address::repeat, t_address::clamp_to_edge);
	constexpr sampler lin(filter::linear, address::clamp_to_edge);
	constexpr sampler nearest(filter::nearest, address::clamp_to_edge);
	float3 dir = shadePanoDir(pos.xy / float2(SHADE_PANO_W, SHADE_PANO_H));
	float4 o = float4(0.0);
	if (u.move.w < 0.5) {
		o = float4(was.read(uint2(pos.xy)));
		float move2 = dot(u.move.xyz, u.move.xyz);
		if (o.a > 0.5 && o.a < 50000.0 && move2 > 1e-8) {
			float moveLen = sqrt(move2);
			if (moveLen > 0.15 * o.a) {
				o = float4(0.0);
			} else {
				float3 q = dir * o.a + u.move.xyz;
				float4 w = float4(was.sample(wrapU, shadePanoUv(normalize(q)), level(0.0)));
				if (w.a > 0.5 && w.a < 50000.0 && abs(w.a - o.a) < 0.25 * max(o.a, w.a) + 2.0)
					o = float4(w.rgb, max(w.a - dot(u.move.xyz, dir), 0.6));
				else
					o = float4(0.0);
			}
		}
	}
	if (L.ssr.x > 0.5 && L.ssr.y > 0.5) {
		float4 c = L.prevViewProjNoJitter * float4(dir, 0.0);
		if (c.w > 1e-4) {
			float2 uvS = c.xy / c.w * 0.5 + 0.5;
			if (min(min(uvS.x, 1.0 - uvS.x), min(uvS.y, 1.0 - uvS.y)) > 0.004) {
				float pd = float(sr.prevDepth.sample(nearest, uvS).r);
				float dist = pd > 60000.0 ? 60000.0 : max(pd / c.w, 0.6);
				float px = 1.0 / float(sr.prevScene.get_width());
				half3 col = sr.prevScene.sample(lin, uvS + float2(-1.25 * px, 0.0)).rgb + sr.prevScene.sample(lin, uvS + float2(1.25 * px, 0.0)).rgb;
				float exPrev = g.exposure.z > 1e-6 ? g.exposure.z : max(g.exposure.x, 1e-6);
				float3 cnow = min(float3(col) * (0.5 * SHADE_PANO_SCALE / exPrev), float3(60000.0));
				float k = o.a > 0.5 && (o.a > 50000.0) == (dist > 50000.0) ? u.k.x : 1.0;
				o = float4(mix(o.rgb, cnow, k), dist);
			}
		}
	}
	return half4(o);
}

static inline float4 shadeWaterPano(float3 p0, float3 r, float t0, float yFloor, constant ShadeFrame &f, constant ShadeLook *L, texture2d<half> pano) {
	constexpr sampler wrapU(filter::linear, s_address::repeat, t_address::clamp_to_edge);
	float3 eye = shadeEye(f.invViewProj);
	float3 o = p0 - eye;
	float tp = t0 * 0.6, t = t0;
	for (int i = 0; i < 6; i++) {
		float3 q = o + r * t;
		float dq = length(q);
		float a = float(pano.sample(wrapU, shadePanoUv(q / dq), level(0.0)).a);
		if (a > 0.5 && a < dq) {
			float lo = tp, hi = t;
			for (int j = 0; j < 2; j++) {
				float m = 0.5 * (lo + hi);
				float3 qm = o + r * m;
				float dm = length(qm);
				float am = float(pano.sample(wrapU, shadePanoUv(qm / dm), level(0.0)).a);
				if (am > 0.5 && am < dm) hi = m; else lo = m;
			}
			float3 qh = o + r * hi;
			float dh = length(qh);
			float3 dirH = qh / dh;
			half4 c = pano.sample(wrapU, shadePanoUv(dirH), level(0.0));
			float ca = float(c.a);
			if (ca > 0.5 && ca < 50000.0 && dh - ca < 2.0 + 0.1 * dh && (eye.y + dirH.y * ca) >= yFloor) {
				float3 rgb = float3(c.rgb) * (1.0 / SHADE_PANO_SCALE);
				return float4(shadeWaterHazed(rgb, p0 + r * hi, p0, f, L), 1.0);
			}
		}
		tp = t;
		t *= 2.0;
		if (tp > 600.0) break;
	}
	return float4(0.0);
}
static inline float2 shadeWaterPanoWanted(float3 p0, float3 r, constant ShadeFrame &f, bool haveDc = false, float4 dcIn = float4(0.0)) {
	float4 dc = haveDc ? dcIn : (f.viewProj * float4(r, 0.0));
	float outside = dc.w <= 1e-4 ? 1.0 : smoothstep(1.0, 1.1, abs(dc.x) / dc.w);
	if (outside <= 0.0) return float2(0.0);
	float4 c0 = f.viewProj * float4(p0, 1.0);
	float3 den = float3(dc.x - dc.w, dc.x + dc.w, dc.y - dc.w);
	float3 te = float3(c0.w - c0.x, -c0.w - c0.x, c0.w - c0.y) / select(den, float3(1e-6), abs(den) < 1e-6);
	te = select(te, float3(1e6), te <= 0.0);
	return float2(outside, clamp(min(te.x, min(te.y, te.z)), 1.0, 400.0));
}
#endif

#ifdef SHADE_SSR_HIER
static SHADE_COLD float4 shadeSsrResolve(bool isHit, float hitW, float2 uv, float3 o, float3 r, float exposure, float prevExposure, constant ShadeFrame &f,
                                         constant ShadeLook *L, constant ShadeResources *R, texture2d<half> scene, depth2d<float> depth, texture2d<half> prev,
                                         float2 fx, float2 fy, bool wide, bool known, float3 pwKnown, float panoW, float t0,
                                         float4 raw = float4(0.0), float3 so = float3(0.0), float3 dso = float3(0.0), bool rawEnd = false, float yFloor = 0.0) {
	float3 c = 0.0;
	float wgt = 0.0;
#if defined(SHADE_SSR_QUAD) && defined(SHADE_SSRH_OWN) && defined(SHADE_SSRH_THIN)
	if (isHit && raw.z > 0.5) {
		float4 h = shadeSsrhPast(raw, so, dso, rawEnd, yFloor, f, depth);
		if (h.w < 0.0) isHit = false;
		else if (h.x != raw.x) {
			float3 hn = so + dso * h.x;
			float2 sz = shadeWaterRenderSize(f, float2(depth.get_width(), depth.get_height()));
			uv = float2(clamp(hn.x * 0.5 + 0.5, 0.5 / sz.x, 1.0 - 0.5 / sz.x), min(hn.y * 0.5 + 0.5, 1.0 - 0.5 / sz.y));
			float4 hw = f.invViewProj * float4(hn, 1.0);
			pwKnown = hw.xyz / hw.w;
			known = true;
			hitW = h.y;
			fx = 0.0;
			fy = 0.0;
			wide = false;
		}
	}
#endif
	if (isHit) {
		c = shadeWaterHitColorCore(uv, o, exposure, prevExposure, f, L, scene, depth, prev, fx, fy, wide, known, pwKnown, R);
		wgt = hitW;
	}
#ifdef SHADE_WATER_PANO
	if (panoW > 0.0 && wgt < 0.999 && R != nullptr) {
		float4 pn = shadeWaterPano(o, r, t0, yFloor, f, L, R->reflPano);
		float pw = pn.a * panoW * (1.0 - wgt);
		c = (c * wgt + pn.rgb * pw) / max(wgt + pw, 1e-6);
		wgt += pw;
	}
#endif
	return float4(c, wgt);
}
#endif

#ifdef SHADE_WATER_EDGE_REFL
static inline bool shadeSsrBelowStart(float2 uv, float3 p0, float3 r, constant ShadeFrame &f, depth2d<float> depth) {
	if (r.y <= 0.0) return false;
	float2 size = shadeWaterRenderSize(f, float2(depth.get_width(), depth.get_height()));
	float z = depth.read(uint2(clamp(uv * size, float2(0.0), size - 1.0)));
	float4 h = f.invViewProj * float4(uv * 2.0 - 1.0, z, 1.0);
	return h.y / h.w < p0.y - 0.3;
}
#endif

static inline float shadeSsrHitT(float2 uv, float3 p0, constant ShadeFrame &f, depth2d<float> depth) {
	float2 sz = shadeWaterRenderSize(f, float2(depth.get_width(), depth.get_height()));
	float z = depth.read(uint2(clamp(uv * sz, float2(0.0), sz - 1.0)));
	if (z <= 0.0) return -1.0;
	float4 hp = f.invViewProj * float4(uv * 2.0 - 1.0, z, 1.0);
	return length(hp.xyz / hp.w - p0);
}

static float4 shadeSsrT(float3 p0, float3 r, float2 pixel, float maxDist, float exposure, float prevExposure, constant ShadeFrame &f,
                       constant ShadeLook *L, texture2d<half> scene, depth2d<float> depth, texture2d<half> prev, texture2d<float> hz,
                       thread float &tHit, float footprint = 1.0, float panoShare = 0.0, constant ShadeResources *R = nullptr, int dev = 0,
                       bool haveDc = false, float4 dcIn = float4(0.0)) {
	tHit = -1.0;
	float2 tex = float2(depth.get_width(), depth.get_height());
	float2 size = shadeWaterRenderSize(f, tex);
	float3 s0 = 0.0, ds = 0.0;
	bool screenEnd = false;
#ifdef SHADE_SSR_HIER
	float2 sz = size;
#ifdef SHADE_SSR_QUAD
	float3 p0Own = p0, rOwn = r;
	p0 = shadeQuadSum(p0) * 0.25;
	r = normalize(shadeQuadSum(r));
#endif
	bool seg = shadeSsrSegment(p0, r, maxDist, f, s0, ds, screenEnd);
	float yFloor = r.y > 0.0 ? p0.y - 0.3 : -1e30;
	float4 hit = float4(0.0, 0.0, 0.0, -1.0);
#ifdef SHADE_SSR_QUAD
	uint2 q = uint2(pixel);
#if defined(SHADE_SSRH_OWN) && !defined(SHADE_PRICE_SHARED)
	float3 so = 0.0, dso = 0.0;
	bool endOwn = false;
	bool ownOk = shadeSsrSegment(p0Own, rOwn, maxDist, f, so, dso, endOwn);
#ifndef SHADE_PRICE_NOMARCH
	if (dev == 1) seg = false;
	if (seg) hit = shadeSsrTraceQuadOwn(s0, ds, so, dso, ownOk, endOwn, yFloor, int(q.x & 1u) + 2 * int(q.y & 1u), f, depth, hz, dev == 2);
#endif
	float4 raw = hit;
#if SHADE_SSR_BEHIND
	bool onRay = hit.w >= 0.0 && hit.w < 5.0;
#else
	bool onRay = hit.w >= 0.0;
#endif
	float3 hitP = float3(0.0);
	if (hit.w >= 0.0) {
		float3 hitNdc = so + dso * hit.x;
		if (onRay) {
			float4 hitW = f.invViewProj * float4(hitNdc, 1.0);
			hitP = hitW.xyz / hitW.w;
		}
		hit = float4(clamp(hitNdc.x * 0.5 + 0.5, 0.5 / sz.x, 1.0 - 0.5 / sz.x), min(hitNdc.y * 0.5 + 0.5, 1.0 - 0.5 / sz.y), hit.y, hit.w);
	}
#define SHADE_SSRH_ONRAY 1
	if (false) {
#else
#ifndef SHADE_PRICE_NOMARCH
	if (seg) hit = shadeSsrTraceQuad(s0, ds, screenEnd, yFloor, int(q.x & 1u) + 2 * int(q.y & 1u), f, depth, hz);
#endif
#ifdef SHADE_PRICE_NOLANE
	if (false) {
#else
	if (hit.w >= 0.0 && hit.w < 5.0) {
#endif
#endif
		float zh = depth.read(uint2(clamp(hit.xy * sz, float2(0.0), sz - 1.0)));
		float4 hp = f.invViewProj * float4(hit.xy * 2.0 - 1.0, zh, 1.0);
		float4 cl = f.viewProj * float4(p0Own + rOwn * max(dot(hp.xyz / hp.w - p0, r), 0.0), 1.0);
		if (cl.w > 1e-4) {
			float2 uvl = cl.xy / cl.w * 0.5 + 0.5;
			if (uvl.y > 0.0 && uvl.y < 1.0) {
				float2 ul = float2(clamp(uvl.x, 0.5 / sz.x, 1.0 - 0.5 / sz.x), uvl.y);
				float zl = depth.read(uint2(clamp(ul * sz, float2(0.0), sz - 1.0)));
				float wh = shadeLinearW(zh, f), wl = shadeLinearW(zl, f);
				if (zl > 0.0 && abs(wl - wh) < max(1.5, 0.08 * wh)) hit.xy = ul;
			}
		}
	}
#elif defined(SHADE_SSRH_DEBUG)
	float3 dbg = 0.0;
	if (seg) hit = shadeSsrTrace(s0, ds, screenEnd, yFloor, f, depth, hz, dbg);
#else
	if (seg) hit = shadeSsrTrace(s0, ds, screenEnd, yFloor, f, depth, hz);
#endif
#ifdef SHADE_PRICE_NOHITSHADE
	hit.w = hit.w * 1e-9 - 1.0;
#endif
#ifdef SHADE_SSRH_ONRAY
#if SHADE_SSR_BEHIND
	float mineT = hit.w < 0.0 ? -1.0 : onRay ? length(hitP - p0Own) : shadeSsrHitT(hit.xy, p0, f, depth);
#else
	float mineT = hit.w < 0.0 ? -1.0 : length(hitP - p0Own);
#endif
#else
	float mineT = hit.w >= 0.0 ? shadeSsrHitT(hit.xy, p0, f, depth) : -1.0;
#endif
	float3 own = float3(hit.xy, mineT);
	float3 nx = quad_shuffle_xor(own, 1), ny = quad_shuffle_xor(own, 2);
#if defined(SHADE_SSRH_DEBUG) && !defined(SHADE_SSR_QUAD)
	if (f.flags.w == 10) { tHit = -2.0; return float4(dbg * float3(1.0 / 8.0, 1.0 / 8.0, 1.0), 1.0); }
#endif
	float2 want = 0.0;
#if defined(SHADE_WATER_PANO) && !defined(SHADE_PRICE_NOPANO)
	if (panoShare > 0.0 && (hit.w < 0.0 || hit.z < 0.999) && R != nullptr && L != nullptr && prevExposure > 0.0) {
#ifdef SHADE_SSR_QUAD
		want = shadeWaterPanoWanted(p0Own, rOwn, f, haveDc, dcIn);
#else
		want = shadeWaterPanoWanted(p0, r, f, haveDc, dcIn);
#endif
		want.x *= min(panoShare, 1.0);
	}
#endif
	if (dev == 4) want = 0.0;
	if (dev == 3) return 0.0;
	if (hit.w < 0.0 && want.x <= 0.0) return 0.0;
	float2 fx = 0.0, fy = 0.0;
	float span = 0.0;
	if (hit.w >= 0.0) {
#ifndef SHADE_PRICE_NOTHIT
		tHit = mineT;
#endif
		float tol = 0.15 * max(mineT, 0.0) + 0.5;
		if (nx.z >= 0.0 && abs(nx.z - mineT) < tol) fx = nx.xy - hit.xy;
		if (ny.z >= 0.0 && abs(ny.z - mineT) < tol) fy = ny.xy - hit.xy;
		fx *= footprint;
		fy *= footprint;
		float2 px = max(abs(fx), abs(fy)) * sz;
		span = max(px.x, px.y);
		if (span > 12.0) {
			fx *= 12.0 / span;
			fy *= 12.0 / span;
		}
	}
#ifdef SHADE_PRICE_NOTAPS
	span = 0.0;
#endif
#ifdef SHADE_SSRH_ONRAY
	return shadeSsrResolve(hit.w >= 0.0, hit.z, hit.xy, p0Own, rOwn, exposure, prevExposure, f, L, R, scene, depth, prev, fx, fy, span > 1.5 && hit.z > 0.15, onRay, hitP, want.x, want.y,
	                       raw, so, dso, endOwn, yFloor);
#undef SHADE_SSRH_ONRAY
#elif defined(SHADE_SSR_QUAD)
	return shadeSsrResolve(hit.w >= 0.0, hit.z, hit.xy, p0Own, rOwn, exposure, prevExposure, f, L, R, scene, depth, prev, fx, fy, span > 1.5, false, float3(0.0), want.x, want.y);
#else
	return shadeSsrResolve(hit.w >= 0.0, hit.z, hit.xy, p0, r, exposure, prevExposure, f, L, R, scene, depth, prev, fx, fy, span > 1.5, false, float3(0.0), want.x, want.y);
#endif
#elif defined(SHADE_SSR_QUAD)
#ifdef SHADE_SSR_LANE
	float3 p0Own = p0, rOwn = r;
#endif
	p0 = shadeQuadSum(p0) * 0.25;
	r = normalize(shadeQuadSum(r));
	bool ok = shadeSsrSegment(p0, r, maxDist, f, s0, ds, screenEnd);
	if (!ok) return 0.0;
	uint2 q = uint2(pixel);
	int chunk = int(q.x & 1u) + 2 * int(q.y & 1u);
	float jitter = shadeNoise(floor(pixel * 0.5), SHADE_WATER_NOISE_FRAME(f));
	float4 hit = shadeSsrMarch(s0, ds, screenEnd, chunk, 4, jitter, f, depth, hz);
	float key = hit.w >= 10.0 ? float(chunk) + 4.0 : hit.w >= 0.0 ? float(chunk) : 8.0;
	float best = shadeQuadMin(key);
	if (best > 7.5) return 0.0;
	float3 mine = key == best ? hit.xyz : float3(0.0);
	float3 h = shadeQuadSum(mine);
#ifdef SHADE_WATER_EDGE_REFL
	if (shadeSsrBelowStart(h.xy, p0, r, f, depth)) return 0.0;
#endif
#ifdef SHADE_SSR_LANE
	if (best < 3.5) {
		float2 sz = shadeWaterRenderSize(f, float2(depth.get_width(), depth.get_height()));
		float zh = depth.read(uint2(clamp(h.xy * sz, float2(0.0), sz - 1.0)));
		float4 hp = f.invViewProj * float4(h.xy * 2.0 - 1.0, zh, 1.0);
		float T = dot(hp.xyz / hp.w - p0, r);
		float4 cl = f.viewProj * float4(p0Own + rOwn * max(T, 0.0), 1.0);
		if (cl.w > 1e-4) {
			float2 uvl = cl.xy / cl.w * 0.5 + 0.5;
			if (uvl.y > 0.0 && uvl.y < 1.0) {
				float2 ul = float2(clamp(uvl.x, 0.5 / sz.x, 1.0 - 0.5 / sz.x), uvl.y);
			float zl = depth.read(uint2(clamp(ul * sz, float2(0.0), sz - 1.0)));
			float wh = shadeLinearW(zh, f), wl = shadeLinearW(zl, f);
			if (zl > 0.0 && abs(wl - wh) < max(1.5, 0.08 * wh)) h.xy = ul;
			}
		}
	}
#endif
	tHit = shadeSsrHitT(h.xy, p0, f, depth);
#ifdef SHADE_PRICE_NOHAZE
	return float4(shadeWaterHitColor(h.xy, p0, exposure, prevExposure, f, nullptr, scene, depth, prev), h.z);
#endif
	return float4(shadeWaterHitColor(h.xy, p0, exposure, prevExposure, f, L, scene, depth, prev), h.z);
#else
	if (!shadeSsrSegment(p0, r, maxDist, f, s0, ds, screenEnd)) return 0.0;
	float4 hit = shadeSsrMarch(s0, ds, screenEnd, 0, 1, shadeNoise(pixel, SHADE_WATER_NOISE_FRAME(f)), f, depth, hz);
	if (hit.w < 0.0) return 0.0;
#ifdef SHADE_WATER_EDGE_REFL
	if (shadeSsrBelowStart(hit.xy, p0, r, f, depth)) return 0.0;
#endif
	tHit = shadeSsrHitT(hit.xy, p0, f, depth);
	return float4(shadeWaterHitColor(hit.xy, p0, exposure, prevExposure, f, L, scene, depth, prev), hit.z);
#endif
}
static inline float4 shadeSsr(float3 p0, float3 r, float2 pixel, float maxDist, float exposure, float prevExposure, constant ShadeFrame &f,
                              constant ShadeLook *L, texture2d<half> scene, depth2d<float> depth, texture2d<half> prev, texture2d<float> hz) {
	float t;
	return shadeSsrT(p0, r, pixel, maxDist, exposure, prevExposure, f, L, scene, depth, prev, hz, t);
}

static inline float shadeWaterFresnel(float cosT) {
	float m = 1.0 - saturate(cosT);
	float m2 = m * m;
	return 0.0204 + 0.9796 * m2 * m2 * m;
}

static inline float shadeGgxSpec(float3 n, float3 v, float3 l, float alpha) {
	float3 h = normalize(l - v);
	float nh = saturate(dot(n, h)), nl = saturate(dot(n, l)), nv = max(dot(n, -v), 1e-3);
	float a2 = alpha * alpha;
	float dd = nh * nh * (a2 - 1.0) + 1.0;
	float D = a2 / (3.14159265 * dd * dd);
	float gv = nl * sqrt(nv * nv * (1.0 - a2) + a2), gl = nv * sqrt(nl * nl * (1.0 - a2) + a2);
	float vis = 0.5 / max(gv + gl, 1e-5);
	return 3.14159265 * D * vis * nl * shadeWaterFresnel(dot(h, -v));
}

static inline float3 shadeWaterSigmaALin(float3 tintLinear) {
	float3 t = max(tintLinear, float3(0.004));
	return float3(0.26, 0.07, 0.035) + 0.09 * -log(t);
}
static inline float3 shadeWaterSigmaA(half3 tint) {
	return float3(0.26, 0.07, 0.035) + float3((-0.09h * 2.2h * 0.693147h) * log2(max(tint, half3(0.08138h))));
}
#define SHADE_WATER_SIGMA_S 0.022

static inline float shadeWaterHash2(float2 c) {
	uint2 i = uint2(int2(c) + int2(32768));
	uint h = i.x * 0x8da6b343u ^ i.y * 0xd8163841u;
	h = (h ^ (h >> 15)) * 0x2c1b3c6du;
	h ^= h >> 12;
	return float(h & 0xffffu) * (1.0 / 65535.0);
}
static inline float shadeWaterValueNoise(float2 x) {
	float2 i = floor(x), fr = x - i;
	float2 u = fr * fr * (3.0 - 2.0 * fr);
	float a = shadeWaterHash2(i), b = shadeWaterHash2(i + float2(1, 0)), c = shadeWaterHash2(i + float2(0, 1)), d = shadeWaterHash2(i + float2(1, 1));
	return mix(mix(a, b, u.x), mix(c, d, u.x), u.y);
}
static inline float3 shadeWaterViewPoint(depth2d<float> depth, uint2 q, float2 size, constant ShadeFrame &f) {
	float z = depth.read(q);
	float4 h = f.invViewProj * float4((float2(q) + 0.5) / size * 2.0 - 1.0, max(z, 1e-7), 1.0);
	return h.xyz / h.w;
}

#ifdef SHADE_WATER_DETAIL
#define SHADE_WATER_DETAIL_SCALE 3.3
#define SHADE_WATER_DETAIL_AMP 0.30
#define SHADE_WATER_LONG 0.6
#define SHADE_WATER_PIXEL 0.7
static inline float2 shadeWaterRot(float2 v) { return float2(0.6 * v.x - 0.8 * v.y, 0.8 * v.x + 0.6 * v.y); }
static inline float2 shadeWaterRotT(float2 v) { return float2(0.6 * v.x + 0.8 * v.y, -0.8 * v.x + 0.6 * v.y); }
#ifndef SHADE_WATER_PATTERN_FAR
#define SHADE_WATER_PATTERN_FAR 0.075
#endif
#ifndef SHADE_WATER_DETAIL_FAR
#define SHADE_WATER_DETAIL_FAR 96.0
#endif
static inline float2 shadeWaterDetailXZ(float2 x) {
	return shadeWaterRot(x) * SHADE_WATER_DETAIL_SCALE + float2(23.7, 41.3);
}
#endif

// (FT2.11, mcopt.shade.water.falls = ShadeWaterIn.cave.w, Gael 2026-10-11: water "cayendo o en cascada se ve muy lisa por afuera y muy
// cuadrada") Moving water, after Photon (MIT snapshot 26c2906e: flowing water's waves run along the current and are ~2-5x stronger
// than still water's) and Complementary / BSL (their waves are laid on every face of the water, the sides too; technique only):
// All of it only in the translucent terrain's variant drawn while moving water is within ~96 blocks (WaterFlowScan; SHADE_LEAN_NOFALLS
// = none near: FT2.10's code exactly, the water shader being bound by registers), faded out from SHADE_WATER_FALL_RANGE x 2/3 to
// SHADE_WATER_FALL_RANGE blocks (inside the scanned box: the switch of variant never shows).
//  - a current (flowing water's top faces, which already carry their waves downstream) roughens them by 1 + SHADE_WATER_FLOW_ROUGH k
//    (the calm of a lake isn't a stream's). (Drawing them out along the flow into streaks was tried and dropped: +0.11 ms on every
//    water pixel, the water shader being bound by registers; Photon doesn't either: its current only aims and speeds its waves.)
//  - falling water's sides get the wave field too, finer and drawn out downward, sliding down, and white water (shadeWaterFallNormal,
//    shadeWaterFallFoam: by the terrain fragment around shadeWaterSurface).
// k: ShadeWaterIn.cave.w (1 = this look, 0 = FT2.10's).
#define SHADE_WATER_FLOW_ROUGH 1.4
#define SHADE_WATER_FALL_RANGE 96.0
static inline float shadeWaterMoving(float k, float3 p) {
	return k * (1.0 - smoothstep(SHADE_WATER_FALL_RANGE * (2.0 / 3.0), SHADE_WATER_FALL_RANGE, length(p)));
}

#ifdef SHADE_WATER_SWELL
#define SHADE_SWELL_COUNT 4
constant int3 SHADE_SWELL[SHADE_SWELL_COUNT] = {
	int3(11, 6, 80), int3(15, 2, 56), int3(8, 14, 48), int3(19, 12, 40),
};
constant float SHADE_SWELL_PHASE[SHADE_SWELL_COUNT] = {0.9, 3.7, 5.3, 2.2};
#define SHADE_SWELL_MEAN 0.46576
#define SHADE_SWELL_VAR 0.1076
static SHADE_COLD float4 shadeWaterSwell(float2 x, float t, float4 dxz, float amp) {
	float4 o = 0.0;
	const float base = 6.2831853 / 512.0;
	for (int i = 0; i < SHADE_SWELL_COUNT; i++) {
		int3 l = SHADE_SWELL[i];
		float2 kv = float2(l.xy) * base;
		float k = length(kv);
		float2 dir = kv / k;
		float s = float(l.z) * 1e-3;
		float ext = max(abs(dot(dir, dxz.xy)), abs(dot(dir, dxz.zw))) * (k * (1.0 / 6.2831853));
		float lod = 1.0 - smoothstep(0.125, 0.25, ext);
		float th = dot(kv, x) + shadeWaterOmega(sqrt(9.81 * k) * 0.62) * t + SHADE_SWELL_PHASE[i];
		float c;
		float sn = sincos(th, c);
		float e = exp(sn - 1.0);
		float sa = s * amp;
		o.xy += dir * (sa * c * e * lod);
		o.z += (s / k) * (e - SHADE_SWELL_MEAN) * lod;
		o.w += sa * sa * SHADE_SWELL_VAR * (1.0 - lod * lod);
	}
	return o;
}
fragment half4 shade_water_bake_swell_fs(float4 pos [[position]], constant ShadeFrame &f [[buffer(16)]]) {
	float2 x = pos.xy * (512.0 / 256.0);
	float t = shadeWaterTime(f);
	const float base = 6.2831853 / 512.0;
	float2 g = 0.0;
	float h = 0.0;
	for (int i = 0; i < SHADE_SWELL_COUNT; i++) {
		int3 l = SHADE_SWELL[i];
		float2 kv = float2(l.xy) * base;
		float k = length(kv);
		float2 dir = kv / k;
		float s = float(l.z) * 1e-3;
		float th = dot(kv, x) + shadeWaterOmega(sqrt(9.81 * k) * 0.62) * t + SHADE_SWELL_PHASE[i];
		float c;
		float sn = sincos(th, c);
		float e = exp(sn - 1.0);
		g += dir * (s * c * e);
		h += (s / k) * (e - SHADE_SWELL_MEAN);
	}
	return half4(half2(g), half(h), half(dot(g, g)));
}
static inline float4 shadeWaterSwellSample(float2 x, float4 dxz, float amp, texture2d<half> swellTex) {
	half4 b = swellTex.sample(shadeWaveSampler, x * (1.0 / 512.0), gradient2d(dxz.xy * (1.0 / 512.0), dxz.zw * (1.0 / 512.0)));
	float2 g = float2(b.xy);
	float var = max(float(b.w) - dot(g, g), 0.0);
	return float4(g * amp, float(b.z), var * (amp * amp));
}
static inline float2 shadeWaterSwellMask(float2 s, float3 v, float k) {
	float2 vh = v.xz * rsqrt(max(dot(v.xz, v.xz), 1e-8));
	float al = dot(s, vh);
	return s + vh * (max(al, -k * (-v.y) * rsqrt(max(1.0 - v.y * v.y, 1e-6))) - al);
}
#ifdef MCOPT_HDR
static inline float shadeWaterOpen(float3 p, constant ShadeFrame &f, constant ShadeWaterParams &wp, texture2d<half> open) {
	if (wp.swell2.x < 0.0) return 1.0;
	constexpr sampler s(filter::linear, address::repeat, coord::normalized);
	float o = float(open.sample(s, shadeWaterXZ(p.xz, f) * (1.0 / 256.0), level(0.0)).r);
	return mix(o, wp.swell2.x, smoothstep(96.0, 120.0, length(p.xz)));
}
#endif
#endif

struct ShadeWaterIn {
	float3 p;
	float3 nFace;
	float footprint;
	float2 flowDir;
	float2 pixel;
	float depth;
	half3 tint;
	half sky;
	half shadow;
	half4 cave;
	float3 lit;
	float4 dxz;
	float exposure;
	float prevExposure;
	constant ShadeLook *look;
	constant ShadeLook *user; // Russet: the player's water settings (ShadeLook vl, grade0.w, user1, user2) wherever ShadeLook is bound,
	                          // HDR or not (they were read from `look`, so without HDR, as with far terrain, none applied)
	constant ShadeResources *res;
	float3 fog;
	float4 detail;
#ifdef SHADE_WATER_SWELL
	float4 swell;
#endif
};

#ifdef SHADE_WATER_DETAIL
constexpr sampler shadeWaveDetailSampler(filter::linear, mip_filter::linear, address::repeat);
static inline float4 shadeWaterDetailIn(ShadeWaterIn w, constant ShadeFrame &f, texture2d<half> waves) {
	const float s = SHADE_WATER_DETAIL_SCALE;
	float far = 1.0 - smoothstep(0.6 * SHADE_WATER_DETAIL_FAR, SHADE_WATER_DETAIL_FAR, length(w.p));
	if (far <= 0.0) return float4(0.0);
	float t = shadeWaterTime(f);
	float2 xa = shadeWaterXZ(w.p.xz, f);
	float2 x = xa - w.flowDir * (t * SHADE_WATER_FLOW_SPEED);
	float2 cell = (floor(xa * 16.0) + 0.5) * (1.0 / 16.0) - w.flowDir * (t * SHADE_WATER_FLOW_SPEED);
#ifdef SHADE_WATER_SMOOTH
	float q = 0.0, nearP = 0.0;
#else
	float near = 1.0 - smoothstep(0.03, 0.065, w.footprint);
	float q = near * SHADE_WATER_PIXEL;
	float nearP = 1.0 - smoothstep(0.6 * SHADE_WATER_PATTERN_FAR, SHADE_WATER_PATTERN_FAR, w.footprint);
#endif
	float g = (1.0 - q) * (s / SHADE_WAVE_TILE);
	half4 d = waves.sample(shadeWaveDetailSampler, shadeWaterDetailXZ(mix(x, cell, q)) * (1.0 / SHADE_WAVE_TILE),
	                       gradient2d(shadeWaterRot(w.dxz.xy) * g, shadeWaterRot(w.dxz.zw) * g));
	return float4(shadeWaterRotT(float2(d.xy)) * (s * far), float(d.z) * far, -float(d.w) * (nearP / 0.19));
}
#endif

#ifdef SHADE_WATER_SMOOTH
static inline float2 shadeWaterCalm(float3 p, constant ShadeFrame &f, constant ShadeWaterParams &wp) {
	float t = shadeWaterTime(f);
	float2 x = shadeWaterXZ(p.xz, f);
	float patch = shadeWaterValueNoise(x * (1.0 / 190.0) + float2(t * 0.011, t * 0.007));
	float3 v = normalize(p - shadeEye(f.invViewProj));
	float graze = 0.55 + 0.45 * smoothstep(0.0, 0.1, abs(v.y));
	float rain = saturate(wp.state.z);
	return float2(mix(wp.swell2.z, 1.0, rain) * (0.6 + 0.8 * patch), mix(wp.swell2.w, 1.3, rain) * (0.75 + 0.5 * patch)) * graze;
}
#endif

static float3 shadeWaterNormal(ShadeWaterIn w, constant ShadeFrame &f, constant ShadeWaterParams &wp, texture2d<half> waves, thread float &height,
                               thread float &pattern, float detail = 1.0) {
	pattern = 0.0;
	float t = shadeWaterTime(f);
	float2 x = shadeWaterXZ(w.p.xz, f) - w.flowDir * (t * SHADE_WATER_FLOW_SPEED);
#ifdef SHADE_LEAN_NOFALLS
	const float mv = 0.0;
#else
	float mv = shadeWaterMoving(float(w.cave.w), w.p);
#endif
#ifdef SHADE_WATER_SMOOTH
	const float fade = 1.0 / 170.0;
#else
	const float fade = 1.0 / 90.0;
#endif
	float strength = wp.tune.x * (1.0 + 1.6 * wp.state.z) * (1.0 + (0.6 + SHADE_WATER_FLOW_ROUGH * mv) * length(w.flowDir)) * exp(-length(w.p) * fade);
#ifdef SHADE_WAVE_BAKE
	if (wp.state.w > 0.5) {
		half4 b = waves.sample(shadeWaveSampler, x * (1.0 / SHADE_WAVE_TILE), gradient2d(w.dxz.xy * (1.0 / SHADE_WAVE_TILE), w.dxz.zw * (1.0 / SHADE_WAVE_TILE)));
		height = float(b.z) * strength;
		float2 gb = float2(b.xy) * strength;
#ifdef SHADE_WATER_DETAIL
		if (detail > 0.0) {
			pattern = w.detail.w;
#ifdef SHADE_WATER_SMOOTH
			float2 calm = shadeWaterCalm(w.p, f, wp);
			height = (float(b.z) * (SHADE_WATER_LONG * calm.x) + w.detail.z * (SHADE_WATER_DETAIL_AMP * detail * calm.y)) * strength;
			gb = (float2(b.xy) * (SHADE_WATER_LONG * calm.x) + w.detail.xy * (SHADE_WATER_DETAIL_AMP * detail * calm.y)) * strength;
#else
			height = (float(b.z) * SHADE_WATER_LONG + w.detail.z * (SHADE_WATER_DETAIL_AMP * detail)) * strength;
			gb = (float2(b.xy) * SHADE_WATER_LONG + w.detail.xy * (SHADE_WATER_DETAIL_AMP * detail)) * strength;
#endif
		}
#ifdef SHADE_WATER_SMOOTH
		else {
			float c = shadeWaterCalm(w.p, f, wp).x;
			gb *= c;
			height *= c;
		}
#endif
#endif
		return normalize(float3(-gb.x, 1.0, -gb.y));
	}
	return float3(0.0, 1.0, 0.0);
#else
	float lap;
	float2 g = shadeWaves(x, t, strength, w.footprint, lap, height);
	return normalize(float3(-g.x, 1.0, -g.y));
#endif
}

#ifdef SHADE_WAVE_BAKE
#define SHADE_WATER_FALL_SCALE 3.0
#define SHADE_WATER_FALL_STRETCH 0.3
#define SHADE_WATER_FALL_SLOPE 0.9
#define SHADE_WATER_FALL_SCROLL (192.0 / SHADE_WATER_CLOCK_WRAP)
#define SHADE_WATER_FALL_FOAM 0.32
#define SHADE_WATER_FALL_SHEET 0.07
#define SHADE_WATER_FOAM_SCROLL (8960.0 / SHADE_WATER_CLOCK_WRAP)
static inline bool shadeWaterIsFall(float ny, float mv, constant ShadeWaterParams &wp) {
	return mv > 0.0 && abs(ny) < 0.5 && wp.state.w > 0.5;
}
static SHADE_COLD float3 shadeWaterFallNormal(ShadeWaterIn w, constant ShadeFrame &f, texture2d<half> waves) {
	float3 nf = w.nFace;
	float3 v = normalize(w.p - shadeEye(f.invViewProj));
	float3 tu = normalize(float3(-nf.z, 0.0, nf.x));
	float2 xa = shadeWaterXZ(w.p.xz, f);
	float ya = w.p.y + f.cameraFract.y + fmod(f.cameraBlock.y, 2048.0);
	float2 c = float2(dot(xa, tu.xz), ya * SHADE_WATER_FALL_STRETCH) * (SHADE_WATER_FALL_SCALE / SHADE_WAVE_TILE);
	c.y += shadeWaterTime(f) * SHADE_WATER_FALL_SCROLL;
	float lod = max(log2(max(w.footprint * (SHADE_WATER_FALL_SCALE * float(SHADE_WAVE_BAKE_SIZE) / SHADE_WAVE_TILE), 1e-4)), 0.0);
	half4 b = waves.sample(shadeWaveSampler, c, level(lod));
	float k = shadeWaterMoving(float(w.cave.w), w.p) * SHADE_WATER_FALL_SLOPE * exp(-length(w.p) * (1.0 / 120.0)) * smoothstep(0.0, 0.3, abs(dot(nf, v)));
	float2 s = float2(b.xy) * (float2(SHADE_WATER_FALL_SCALE, SHADE_WATER_FALL_SCALE * SHADE_WATER_FALL_STRETCH) * k);
	return normalize(nf - s.x * tu - s.y * float3(0.0, 1.0, 0.0));
}
static SHADE_COLD float shadeWaterFallFoam(float3 p, float3 nf, float footprint, float mv, constant ShadeFrame &f) {
	float3 tu = normalize(float3(-nf.z, 0.0, nf.x));
	float2 xa = shadeWaterXZ(p.xz, f);
	float ya = p.y + f.cameraFract.y + fmod(f.cameraBlock.y, 2048.0);
	float2 q = float2(dot(xa, tu.xz) * 7.0, ya * 0.35 + shadeWaterTime(f) * SHADE_WATER_FOAM_SCROLL);
	float nz = 0.5 * shadeWaterValueNoise(q) + 0.3 * shadeWaterValueNoise(q * 2.0 + float2(17.3, 5.1)) + 0.2 * shadeWaterValueNoise(q * 4.0 + float2(3.7, 41.9));
	float near = 1.0 - smoothstep(0.03, 0.08, footprint);
	return (SHADE_WATER_FALL_SHEET + SHADE_WATER_FALL_FOAM * mix(0.3, smoothstep(0.45, 0.8, nz), near)) * (min(shadeWaterMoving(mv, p), 1.5) * exp(-length(p) * (1.0 / 120.0)));
}
#endif

static float shadeWaterCaustics(float3 pf, float dy, constant ShadeFrame &f, constant ShadeWaterParams &wp, float3 l, float soft) {
	float2 x = shadeWaterXZ(pf.xz + l.xz / max(l.y, 0.25) * dy, f);
	float kk = min(dy, 5.0) * 0.25 * 3.2 * wp.tune.x * (1.0 + 0.8 * wp.state.z) * soft;
	return shadeCausticFocus(x, shadeWaterTime(f), kk);
}

static inline float shadeWaterFoam(float foam, float height, float2 pxz, float2 uvR, float2 size, float dist, constant ShadeFrame &f, depth2d<float> depth) {
	float2 x = shadeWaterXZ(pxz, f);
	float t = shadeWaterTime(f);
	float nz = 0.65 * shadeWaterValueNoise(x * 1.7 + float2(t * 0.11, t * 0.07)) + 0.35 * shadeWaterValueNoise(x * 4.3 - float2(t * 0.17, -t * 0.13));
	foam *= smoothstep(0.42, 0.72, nz) * saturate(height * 12.0 + 0.3);
	uint2 q = uint2(min(uvR * size, size - 2.0));
	float3 f0 = shadeWaterViewPoint(depth, q, size, f), fx = shadeWaterViewPoint(depth, q + uint2(1, 0), size, f),
	       fz = shadeWaterViewPoint(depth, q + uint2(0, 1), size, f);
	float3 fn = cross(fx - f0, fz - f0);
	float upness = abs(fn.y) / max(length(fn), 1e-6);
	return foam * smoothstep(0.55, 0.85, upness) * (1.0 - smoothstep(16.0, 28.0, dist));
}

static inline float shadeWaterMirrorCalm(constant ShadeWaterParams &wp) { return wp.swell2.y > 0.0 ? wp.swell2.y : 0.55; }

#ifdef SHADE_WATER_MIRROR_AA
static inline float shadeWaterRippleVar(float3 n, constant ShadeWaterParams &wp) {
	float3 dx = n - quad_shuffle_xor(n, 1), dy = n - quad_shuffle_xor(n, 2);
	return min(0.5 * (dot(dx, dx) + dot(dy, dy)), 0.18) * wp.mirror.x;
}
static inline float shadeWaterCalmAA(float calm, float kr2) { return min(calm + (1.0 - calm) * kr2 * (1.0 / 0.18), 1.0); }
#define SHADE_MIRROR_CALM(wp, w) shadeWaterCalmAA(shadeWaterMirrorCalm(wp) - 0.4 * float((w).cave.y), rippleVar)
#else
#define SHADE_MIRROR_CALM(wp, w) (shadeWaterMirrorCalm(wp) - 0.4 * float((w).cave.y))
#endif

#ifdef SHADE_WATER_SWELL
static inline float3 shadeWaterMirrorN(float3 n, float3 nFace, float calm, float2 sw, float share) {
	if (all(sw == 0.0)) return normalize(mix(n, nFace, calm));
	float3 nr = normalize(mix(normalize(n * (1.0 / n.y) + float3(sw.x, 0.0, sw.y)), nFace, calm));
	return normalize(nr * (1.0 / nr.y) + float3(-sw.x, 0.0, -sw.y) * share);
}
#endif

static float3 shadeWaterAbove(ShadeWaterIn w, constant ShadeFrame &f, constant ShadeWaterParams &wp, texture2d<half> lut, sampler lutS,
                              texture2d<half> scene, depth2d<float> depth, texture2d<half> prev, texture2d<half> waves, texture2d<float> hz SHADE_RH_PARAMS) {
	float3 pe = w.p - shadeEye(f.invViewProj);
	float dist = length(pe);
	float3 v = pe / max(dist, 1e-4);
	bool top = w.nFace.y > 0.5;
	float height = 0.0, pattern = 0.0;
#ifdef SHADE_WFAR_ANY
	float farT = shadeWaterFarT(wp, dist);
#endif
	float3 n = w.nFace;
#ifdef SHADE_WATER_SWELL
	float cosV0 = 0.0;
	float2 sw = 0.0;
#endif
	if (top) {
		n = shadeWaterNormal(w, f, wp, waves, height, pattern);
#if defined(SHADE_WEATHER) && defined(SHADE_RIPPLES)
		if (wp.state.z > 0.02 && w.sky > 0.95h) {
			float rf = 1.0 - smoothstep(0.03, 0.06, w.footprint);
			if (rf > 0.0) {
				float2 rs = shadeWxRipples(shadeWxXZ(w.p.xz, f), f.sunPath.w, min(wp.state.z * 1.1, 1.0), w.footprint) * (rf * 1.4);
				n = normalize(n + float3(-rs.x, 0.0, -rs.y));
			}
		}
#endif
		float graze = 1.0 - saturate(-v.y);
		n = normalize(mix(n, float3(0.0, 1.0, 0.0), 0.8 * graze * graze * graze * graze));
#ifdef SHADE_WATER_SWELL
		if (any(w.swell != 0.0)) {
			cosV0 = max(dot(-v, n), 0.02);
			sw = shadeWaterSwellMask(w.swell.xy, v, wp.swell.y);
			n = normalize(n * (1.0 / n.y) + float3(-sw.x, 0.0, -sw.y));
		}
#endif
	}
	float cosV = max(dot(-v, n), 0.02);
#ifdef SHADE_WATER_SWELL
	if (cosV0 > 0.0) {
		float c = mix(cosV0, cosV, wp.swell.w);
		cosV = sqrt(c * c + w.swell.w * wp.swell.w);
	}
#endif
#ifdef SHADE_WATER_MIRROR_AA
	float rippleVar = shadeWaterRippleVar(n, wp);
#endif
	float fres = min(shadeWaterFresnel(cosV) * wp.tune.z, 1.0);
#ifdef SHADE_LEAN_ABOVE
#ifdef SHADE_WATER_SWELL
	float3 rr = reflect(v, shadeWaterMirrorN(n, w.nFace, SHADE_MIRROR_CALM(wp, w), sw, wp.swell3.x));
#else
	float3 rr = reflect(v, normalize(mix(n, w.nFace, SHADE_MIRROR_CALM(wp, w))));
#endif
	rr = normalize(float3(rr.x, max(rr.y, 0.01), rr.z));
	float4 dcRr = f.viewProj * float4(rr, 0.0);
#endif
	float tHit = -1.0;
#if defined(SHADE_SSR) && defined(SHADE_LEAN_ABOVE)
	float4 ssrHit = float4(0.0);
	float ssrW = 0.0;
	float fq = shadeQuadMax(shadeWaterFresnel(cosV));
#ifdef SHADE_WFAR_SSR
	float farSsr = 1.0 - farT, farQ = shadeQuadMax(farSsr);
	if (!SHADE_FAR_NOSSR && farQ > 0.0 && fq > 0.022 && wp.tune.y > 0.0 && !SHADE_WDEV_IS(f, SHADE_WDEV_NO_SSR)) {
		ssrHit = shadeSsrT(w.p + n * 0.02, rr, w.pixel, wp.tune.y, w.exposure, w.prevExposure, f, w.look, scene, depth, prev, hz, tHit, wp.mirror.y, top ? wp.mirror.z : 0.0, w.res, 0, true, dcRr);
		ssrW = ssrHit.a * smoothstep(0.022, 0.03, fq) * farSsr;
	}
#else
	if (fq > 0.022 && wp.tune.y > 0.0 && !SHADE_WDEV_IS(f, SHADE_WDEV_NO_SSR)) {
		ssrHit = shadeSsrT(w.p + n * 0.02, rr, w.pixel, wp.tune.y, w.exposure, w.prevExposure, f, w.look, scene, depth, prev, hz, tHit, wp.mirror.y, top ? wp.mirror.z : 0.0, w.res, int(wp.far.z), true, dcRr);
		ssrW = ssrHit.a * smoothstep(0.022, 0.03, fq);
	}
#endif
#endif

	float2 tex = float2(scene.get_width(), scene.get_height());
	float2 size = shadeWaterRenderSize(f, tex);
	float2 uv = w.pixel / size;
	float wSurf = shadeLinearW(w.depth, f);
	uint2 px0 = uint2(min(w.pixel, size - 1.0));
	float w0 = shadeWaterSceneW(depth, px0, f);
	float2 uvR = uv;
	float wR = w0;
	if (w0 < SHADE_WATER_SKY_W || dist < 48.0) {
		float dw0 = w0 < SHADE_WATER_SKY_W ? w0 - wSurf : 64.0;
		float3 tilt = (f.view * float4(n - w.nFace, 0.0)).xyz;
#ifdef SHADE_WATER_DETAIL
		float2 shift = tilt.xy * (0.16 * min(max(dw0, 0.0), 4.0));
#else
		float2 shift = tilt.xy * (0.4 * min(max(dw0, 0.0), 6.0));
#endif
		if (w.user != nullptr) shift *= w.user->user1.w;
		uvR = clamp(uv + float2(f.proj[0][0] * shift.x, f.proj[1][1] * shift.y) * (0.5 / max(wSurf, 0.5)), 0.5 / size, 1.0 - 0.5 / size);
		uint2 pxR = uint2(uvR * size);
		wR = all(pxR == px0) ? w0 : shadeWaterSceneW(depth, pxR, f);
		if (wR < wSurf) {
			uvR = uv;
			wR = w0;
		}
	}
	// Russet: a top face with no floor drawn under it. At the edge of its render distance the game leaves a chunk's lower
	// sections out while it draws its water. Far terrain draws its own water's body there (its tops, at the surface:
	// columns.metal meshUnder) behind everything, its depth x 1e-3: taken at its own depth it is what this water shows, through
	// no more water. Where nothing is drawn at all, an average floor (a quarter of the light) at an average depth. As bottomless
	// water it drew a band of deep water's colour along the edge, which shows with clear water. The fill is told by its depth
	// against the surface's (reversed z: under a thousandth of it, which nothing real behind the water comes near short of the
	// far plane), not by its distance read as is: with the projection's far plane, z x 1e-3 reads as about the far plane's
	// distance, a floor hundreds of blocks down, and the band stayed (2026-12-01).
	bool guessFloor = false;
	float zR0 = depth.read(uint2(uvR * size));
	if (top && (wR > 2e4 || zR0 < w.depth * 2e-3)) {
		float zR = zR0;
		float wFill = zR > 0.0 ? shadeLinearW(min(zR * 1e3, 1.0), f) : 0.0;
		if (wFill > wSurf - 1.0) wR = max(wFill, wSurf);
		else guessFloor = true;
	}
	bool hasFloor = wR < SHADE_WATER_SKY_W;
	float lView = guessFloor ? SHADE_WATER_GUESS_DEPTH / max(-v.y, 0.05) : hasFloor ? max(wR - wSurf, 0.0) * dist / max(wSurf, 1e-3) : 1e4;
	float dy = top ? lView * saturate(-v.y) : lView * 0.5;
	half3 sigmaA = half3(shadeWaterSigmaA(w.tint));
	half sigmaS = half(SHADE_WATER_SIGMA_S);
	if (w.user != nullptr) {
		float4 uw = w.user->vl;
		if (uw.w > 0.0) sigmaA = mix(sigmaA, half3(shadeWaterSigmaALin(uw.rgb)), half(uw.w));
		float clarity = w.user->grade0.w;
		if (clarity > 0.0) {
			sigmaA /= half(clarity);
			// Russet: clearer water scatters less as well (2026-12-01: at clarity 300 only the absorption fell, so the light the
			// water scattered back up was absorbed less and the seabed was under a pale cyan haze, seen from high up)
			sigmaS /= half(clarity);
		}
	}
	half3 sigmaT = sigmaA + sigmaS;
	half3 tBottom = hasFloor || guessFloor ? exp(-sigmaT * half(min(lView + dy, 512.0))) : half3(0.0h);
	half3 tView = hasFloor || guessFloor ? exp(-sigmaT * half(min(lView, 512.0))) : half3(0.0h);
	float3 bottom = float3(0.0);
#ifdef SHADE_PRICE_NOBOTTOM
	bottom = float3(0.02, 0.05, 0.08);
#else
	if (guessFloor) bottom = w.lit * 0.25;
	else if (hasFloor && max3(tBottom.r, tBottom.g, tBottom.b) * half(1.0 - fres) > 2e-4h) {
		bottom = shadeWaterSceneRadiance(scene.sample(shadeWaterLinear, uvR * size / tex).rgb, w.exposure);
#if defined(SHADE_CAUSTICS) && !defined(SHADE_PRICE_NOCAUSTICS)
		if (!SHADE_FAR_NOCAUS && top && wp.tune.w > 0.0 && dy > 0.05 && dy < 18.0) {
			float sv = saturate(float(w.shadow));
			float sunL = f.lightDirWorld.w > 0.5 ? sv * 4.0 / (3.0 * sv + 1.0) * saturate(f.lightDirWorld.y * 4.0) * smoothstep(0.55, 0.9, float(w.sky)) : 0.0;
			float torchL = float(w.cave.x) * (1.0 - sunL);
			float light = sunL + torchL;
			float2 lod = shadeCausticLod(w.footprint);
			float fade = light * exp(-dy * 0.2) * saturate(dy * 3.0) * lod.y;
			if (fade > 0.02) {
				float3 cl = sunL >= torchL ? f.lightDirWorld.xyz : float3(0.0, 1.0, 0.0);
				float c = shadeWaterCaustics(w.p + v * lView, dy, f, wp, cl, lod.x);
				float g = 0.75 * fade * wp.tune.w, e = c * 0.8 - 1.0;
				bottom *= 1.0 + e * (e > 0.0 ? min(g * wp.mirror.w, 3.0) : min(g, 1.0));
			}
		}
#endif
	}
#endif
	float3 inScatter = w.lit * float3(exp(-sigmaT * 2.0h) * (sigmaS / sigmaT) * 0.8h);
	float3 body = bottom * float3(tBottom) + inScatter * float3(1.0h - tView);
#if defined(SHADE_WATER_DETAIL) && !defined(SHADE_WATER_SMOOTH)
	body *= 1.0 + 0.13 * clamp(pattern, -1.5, 2.5) + 0.35 * smoothstep(0.9, 2.0, pattern);
#endif
#ifdef SHADE_WATER_SWELL
	if (top && wp.swell.z > 0.0 && f.lightDirWorld.w > 0.5 && any(w.swell.xy != 0.0)) {
		float3 l = f.lightDirWorld.xyz;
		float2 vh = v.xz * rsqrt(max(dot(v.xz, v.xz), 1e-8)), lh = l.xz * rsqrt(max(dot(l.xz, l.xz), 1e-8));
		float ahead = saturate(dot(vh, lh));
		float low = smoothstep(0.0, 0.05, l.y) * (1.0 - smoothstep(0.12, 0.45, l.y));
		float crest = saturate(w.swell.z * 2.5 + 0.5);
		float face = saturate(dot(w.swell.xy, vh) * 20.0);
		float g = wp.swell.z * ahead * ahead * ahead * low * crest * crest * face * float(w.shadow);
		if (g > 0.0) body += f.sunColor.rgb * float3(exp(-sigmaT * 1.5h) * (half3(SHADE_WATER_SIGMA_S) / sigmaT)) * (4.0 * g);
	}
#endif

	float open = float(shadeSkyCurve(w.sky));
	float3 r = reflect(v, n);
	float3 rs = float3(r.x, abs(r.y), r.z);
#ifndef SHADE_LEAN_ABOVE
#ifdef SHADE_WATER_SWELL
	float3 rr = reflect(v, shadeWaterMirrorN(n, w.nFace, SHADE_MIRROR_CALM(wp, w), sw, wp.swell3.x));
#else
	float3 rr = reflect(v, normalize(mix(n, w.nFace, SHADE_MIRROR_CALM(wp, w))));
#endif
	rr = normalize(float3(rr.x, max(rr.y, 0.01), rr.z));
	float4 dcRr = f.viewProj * float4(rr, 0.0);
#endif
	float3 rl = normalize(mix(rs, rr, 0.6));
#if defined(SHADE_SSR) && defined(SHADE_LEAN_ABOVE)
	bool needSkyRefl = ssrW < 0.999;
#else
	bool needSkyRefl = true;
#endif
	float3 refl = 0.0;
	if (needSkyRefl) {
#ifdef SHADE_WOFF_REFL
		refl = 0.0;
#elif defined(SHADE_WOFF_FAST)
		if (open > 0.001) refl = shadeWaterSkyRefl(rl, rr, w.p, 0.0, f, w.look, w.res, lut, lutS, depth, prev, 1.0, true, dcRr) * open;
#elif defined(SHADE_PRICE_NOSKY)
		if (open > 0.001) refl = shadeSkyLookup(rl, lut, lutS, f) * open;
#elif defined(SHADE_WFAR_SKY)
		if (open > 0.001) refl = shadeWaterSkyRefl(rl, rr, w.p, SHADE_FAR_NOSKY ? 0.0 : w.prevExposure, f, w.look, w.res, lut, lutS, depth, prev, 1.0 - farT, true, dcRr) * open;
#else
		if (open > 0.001) refl = shadeWaterSkyRefl(rl, rr, w.p, w.prevExposure, f, w.look, w.res, lut, lutS, depth, prev, 1.0, true, dcRr) * open;
#endif
#ifndef SHADE_WOFF_REFL
		if (w.cave.z > 0.0h) {
#else
		if (false) {
#endif
			float sk = shadeLuma(shadeSkyLookup(float3(rl.x, max(rl.y, 0.0), rl.z), lut, lutS, f));
			float3 env = w.lit * (0.5 * sk / max(shadeLuma(f.ambientSky.rgb), 1e-6));
			refl = mix(refl, env, float(w.cave.z));
		}
	}
	float hitWeight = 0.0;
#ifdef SHADE_SSR
#ifdef SHADE_LEAN_ABOVE
	hitWeight = ssrW;
	refl = mix(refl, ssrHit.rgb, hitWeight);
#else
	float fq = shadeQuadMax(shadeWaterFresnel(cosV));
	if (fq > 0.022 && wp.tune.y > 0.0 && !SHADE_WDEV_IS(f, SHADE_WDEV_NO_SSR)) {
		float4 hit = shadeSsrT(w.p + n * 0.02, rr, w.pixel, wp.tune.y, w.exposure, w.prevExposure, f, w.look, scene, depth, prev, hz, tHit, wp.mirror.y);
		hitWeight = hit.a * smoothstep(0.022, 0.03, fq);
		refl = mix(refl, hit.rgb, hitWeight);
	}
#endif
#endif
#ifdef SHADE_WATER_RHIST
	if (wp.rhist.x > 0.0) {
		float3 rlo = float3(shadeQuadMin(refl.r), shadeQuadMin(refl.g), shadeQuadMin(refl.b));
		float3 rhi = float3(shadeQuadMax(refl.r), shadeQuadMax(refl.g), shadeQuadMax(refl.b));
		bool hitV = hitWeight > 0.5 && tHit > 0.0;
		float vNow = hitV ? min(dist + tHit, 50000.0) : 60000.0;
		bool front = wSurf <= w0 * 1.0005 + 0.01;
		if (top && front && wp.rhist.y > 0.5 && w.look != nullptr) {
			float4 pc = w.look->prevViewProjNoJitter * (hitV ? float4(w.p + v * tHit, 1.0) : float4(v, 0.0));
			if (pc.w > 1e-4) {
				float2 tp = ((pc.xy / pc.w + f.jitter.zw) * 0.5 + 0.5) * size - 0.5;
				float2 b0 = floor(tp), fr = tp - b0;
				float3 acc = 0.0;
				float wsum = 0.0;
				for (int k = 0; k < 4; k++) {
					int2 q = int2(b0) + int2(k & 1, k >> 1);
					if (any(q < 0) || any(float2(q) > size - 1.0)) continue;
					half4 h = rhPrev.read(uint2(q));
					float a = float(h.a) * -wp.rhist.z;
					float wk = ((k & 1) != 0 ? fr.x : 1.0 - fr.x) * ((k >> 1) != 0 ? fr.y : 1.0 - fr.y);
					if (a > 0.0 && abs(a - vNow) < 0.2 * vNow + 1.0) {
						acc += float3(h.rgb) * wk;
						wsum += wk;
					}
				}
				if (wsum > 0.3) {
					float3 pad = ((rhi - rlo) * 0.5 + rhi * 0.05) * wp.rhist.w;
					refl = mix(refl, clamp(acc / wsum, rlo - pad, rhi + pad), wp.rhist.x * saturate(wsum * 2.0 - 0.6));
				}
			}
		}
		if (top && front) rhOut.write(half4(half3(clamp(refl, 0.0, 60000.0)), half(vNow * wp.rhist.z)), uint2(w.pixel));
	}
#endif
	float soft = smoothstep(0.15, 0.85, float(w.shadow));
	float glintMask = soft * open * (1.0 - hitWeight);
	float3 glint = float3(0.0);
#if !defined(SHADE_PRICE_NOGLINT) && !defined(SHADE_WOFF_GLINT) && !defined(SHADE_WOFF_REFL)
	if (glintMask > 0.0) {
#ifdef SHADE_WATER_GLINT_GRAZE
		float far = saturate(dist / 110.0) * (1.0 - smoothstep(0.1, 0.4, -v.y));
#else
		float far = saturate(dist / 110.0);
#endif
		float alpha = 0.035 * wp.swell3.z + 0.10 * far + 0.06 * wp.state.z;
#ifdef SHADE_WATER_SWELL
		alpha = sqrt(alpha * alpha + w.swell.w);
#endif
#ifdef SHADE_WATER_MIRROR_AA
		alpha = sqrt(alpha * alpha + rippleVar);
#endif
		float spec = shadeGgxSpec(n, v, f.lightDirWorld.xyz, alpha);
#if defined(SHADE_WATER_GLITTER) && defined(SHADE_WATER_DETAIL)
		if (top && wp.swell3.y > 0.0 && spec > 0.0) {
			float near = (1.0 - smoothstep(0.08, 0.6, w.footprint)) * wp.swell3.y;
			if (near > 0.0) {
				float3 l = f.lightDirWorld.xyz;
				float nl = max(dot(n, l), 0.02);
				float k = min(1.5 * wp.tune.x, 7.1 * nl * rsqrt(max(1.0 - nl * nl, 1e-4)));
				float3 nr = normalize(n * (1.0 / max(n.y, 0.1)) + float3(w.detail.y * k, 0.0, -w.detail.x * k));
				float r = max(dot(nr, l), 0.0) / nl;
				float dfar = 1.0 - smoothstep(0.6 * SHADE_WATER_DETAIL_FAR, SHADE_WATER_DETAIL_FAR, length(w.p));
				float keep = saturate(log2(1.9 / max(w.footprint, 1e-3)) * (1.0 / 4.3));
				float s2 = 0.0059 * k * k * dfar * dfar * keep * saturate(1.0 - nl * nl) / (nl * nl);
				float contrast = (r * r) * (r * r) / (1.0 + 6.0 * s2 + 3.0 * s2 * s2);
				spec *= clamp(1.0 + (contrast - 1.0) * near, 0.0, 16.0);
			}
		}
#endif
		glint = f.sunColor.rgb * min(spec, 60.0) * glintMask;
	}
#endif

	float3 color = mix(body, refl, fres) + glint * (wp.tune.z * (w.user != nullptr ? w.user->user2.x : 1.0));
	if (f.flags.w == 5) return float3(hitWeight, fres, 0.0) / max(w.exposure, 1e-3);

#if defined(SHADE_SSRH_DEBUG) && defined(SHADE_LEAN_ABOVE)
	if (f.flags.w == 10) return (tHit == -2.0 ? ssrHit.rgb : float3(0.0, 0.0, 0.2)) / max(w.exposure, 1e-3);
#endif
	if (f.flags.w == 6) return float3(saturate(lView / 16.0), saturate(dy / 8.0), hasFloor ? 0.0 : 1.0) / max(w.exposure, 1e-3);

#if defined(SHADE_WATER_RTR) && !defined(SHADE_PRICE_NORTR)
	if (!SHADE_FAR_NORTR && wp.swell3.w > 0.0 && w.prevExposure > 0.0 && w.look != nullptr && w.res != nullptr && w.look->ssr.y > 0.5) {
		float3 qlo = float3(shadeQuadMin(color.r), shadeQuadMin(color.g), shadeQuadMin(color.b));
		float3 qhi = float3(shadeQuadMax(color.r), shadeQuadMax(color.g), shadeQuadMax(color.b));
#ifdef SHADE_WFAR_RTR
		float kT = wp.swell3.w * fres * (1.0 - farT);
#else
		float kT = wp.swell3.w * fres;
#endif
		if (top && kT >= 0.04) {
			bool far = !(hitWeight > 0.5 && tHit > 0.0);
			float4 pc = w.look->prevViewProjNoJitter * (far ? float4(v, 0.0) : float4(w.p + v * tHit, 1.0));
			float2 uvp = pc.xy / pc.w * 0.5 + 0.5;
			if (pc.w > 0.0 && all(uvp > 0.0) && all(uvp < 1.0)) {
				constexpr sampler nearestClamp(filter::nearest, address::clamp_to_edge, coord::normalized);
				float pd = float(w.res->prevDepth.sample(nearestClamp, uvp).r);
				float vd = wSurf;
				if (pd < 60000.0 && abs(pd - vd) < 0.3 * vd + 1.0) {
					float3 hp = float3(prev.sample(shadeWaterLinear, uvp).rgb) / w.prevExposure;
					float3 pad = (qhi - qlo) * 0.25 + qhi * 0.02;
					color = mix(color, clamp(hp, qlo - pad, qhi + pad), kT);
				}
			}
		}
	}
#endif

#if defined(SHADE_FOAM) && !defined(SHADE_PRICE_NOFOAM)
	if (top && hasFloor && dist < 28.0) {
		float shore = min(dy, lView * 0.7);
		float edge = 0.10 + 0.16 * saturate(height * 9.0);
		float foam = (1.0 - smoothstep(0.0, edge, shore)) * smoothstep(0.0, 0.03, shore + 0.02);
		if (foam > 0.01) {
			foam = shadeWaterFoam(foam, height, w.p.xz, uvR, size, dist, f, depth);
			color = mix(color, w.lit * 0.5, foam * (w.user != nullptr ? 0.3 * w.user->user1.z : 0.3));
		}
	}
#endif
	return color;
}

static float3 shadeWaterBelow(ShadeWaterIn w, constant ShadeFrame &f, constant ShadeWaterParams &wp, texture2d<half> lut, sampler lutS,
                              texture2d<half> scene, depth2d<float> depth, texture2d<half> prev, texture2d<half> waves, texture2d<float> hz) {
	float3 pe = w.p - shadeEye(f.invViewProj);
	float dist = length(pe);
	float3 v = pe / max(dist, 1e-4);
	float height;
	float pattern;
	float3 up = shadeWaterNormal(w, f, wp, waves, height, pattern, 0.6);
	up = normalize(float3(up.x * 1.8, up.y, up.z * 1.8));
	float3 n = -up;
	float3 t = refract(v, n, 1.333);
	bool tir = dot(t, t) < 1e-6;
	float fres = tir ? 1.0 : shadeWaterFresnel(dot(t, up));
	float2 tex = float2(scene.get_width(), scene.get_height());
	float2 size = shadeWaterRenderSize(f, tex);
	float2 uv = w.pixel / size;
	float3 above = 0.0;
	if (!tir) {
		float3 tilt = (f.view * float4(up - float3(0.0, 1.0, 0.0), 0.0)).xyz;
		float wSurf = shadeLinearW(w.depth, f);
		float2 uvR = clamp(uv + float2(f.proj[0][0] * tilt.x, f.proj[1][1] * tilt.y) * (1.2 / max(wSurf, 0.5)), 0.5 / size, 1.0 - 0.5 / size);
		float wR = shadeWaterSceneW(depth, uint2(uvR * size), f);
		if (wR < SHADE_WATER_SKY_W) {
			above = shadeWaterSceneRadiance(scene.sample(shadeWaterLinear, uvR * size / tex).rgb, w.exposure);
		} else {
			float3 sky = shadeSkyLookup(t, lut, lutS, f);
			float ct = dot(t, f.lightDirWorld.xyz);
			float cloudT = 1.0;
			if (w.look != nullptr && w.res != nullptr && w.look->clouds0.w > 0.5) {
				float4 cc = w.look->viewProjNoJitter * float4(t, 0.0);
				float ws = 0.0;
				if (cc.w > 1e-4) {
					float2 cuv = cc.xy / cc.w * 0.5 + 0.5;
					ws = saturate(min(cuv.x, 1.0 - cuv.x) * 10.0) * saturate(min(cuv.y, 1.0 - cuv.y) * 10.0);
				}
				float4 cd = ws >= 0.999 ? shadeCloudsScreen(t, *w.look, w.res->cloudScreen)
				          : ws > 0.0 ? mix(shadeCloudsDome(t, *w.look, w.res->cloudDome), shadeCloudsScreen(t, *w.look, w.res->cloudScreen), ws)
				          : shadeCloudsDome(t, *w.look, w.res->cloudDome);
				sky = sky * cd.a + cd.rgb;
				cloudT = cd.a;
			}
			if (f.lightDirWorld.w > 0.5) sky += f.sunColor.rgb * (exp((ct - 1.0) * 6000.0) * 30.0 + exp((ct - 1.0) * 400.0) * 0.35) * float(w.shadow) * cloudT;
			above = sky;
		}
		above *= float(shadeSkyCurve(w.sky)) * 0.6 + 0.4;
	}
	float3 below = w.fog * (0.65 + 0.5 * saturate(height * 7.0 + 0.3));
#ifdef SHADE_SSR
	if (shadeQuadMax(fres) > 0.05 && wp.tune.y > 0.0) {
		float3 nTir = normalize(mix(n, float3(0.0, -1.0, 0.0), 0.7));
		float4 hit = shadeSsr(w.p + n * 0.02, reflect(v, nTir), w.pixel, min(wp.tune.y, 28.0), w.exposure, 0.0, f, w.look, scene, depth, prev, hz);
		below = mix(below, hit.rgb, hit.a);
	}
#endif
	return mix(above, below, fres);
}

static float3 shadeWaterSurface(ShadeWaterIn w, constant ShadeFrame &f, constant ShadeWaterParams &wp, texture2d<half> lut, sampler lutS,
                                texture2d<half> scene, depth2d<float> depth, texture2d<half> prev, texture2d<half> waves, texture2d<float> hz SHADE_RH_PARAMS) {
	if (SHADE_CAMERA_UNDERWATER(f) && w.nFace.y < -0.5) return shadeWaterBelow(w, f, wp, lut, lutS, scene, depth, prev, waves, hz);
	return shadeWaterAbove(w, f, wp, lut, lutS, scene, depth, prev, waves, hz SHADE_RH_ARGS);
}

static float4 shadeGlossy(float3 radiance, float alpha, float3 p, float3 n, float2 pixel, half sky, half shadow, float exposure,
                          float prevExposure, constant ShadeFrame &f, constant ShadeLook *L, constant ShadeResources *R, constant ShadeWaterParams &wp,
                          texture2d<half> lut, sampler lutS, texture2d<half> scene, depth2d<float> depth, texture2d<half> prev, texture2d<float> hz) {
	float3 pe = p - shadeEye(f.invViewProj);
	float dist = length(pe);
	float3 v = pe / max(dist, 1e-4);
	float cosV = saturate(dot(-v, n));
	float m = 1.0 - cosV;
	float m2 = m * m;
	float fres = (0.04 + 0.96 * m2 * m2 * m) * wp.tune.z;
	float open = float(shadeSkyCurve(sky));
	float3 r = reflect(v, n);
	float3 refl = shadeWaterSkyRefl(float3(r.x, abs(r.y), r.z), float3(r.x, abs(r.y), r.z), p, prevExposure, f, L, R, lut, lutS, depth, prev) * open;
	float hitWeight = 0.0;
#ifdef SHADE_SSR
	if (wp.state.x > 0.5 && wp.tune.y > 0.0 && shadeQuadMax(fres) > 0.03) {
		float4 hit = shadeSsr(p + n * 0.02, r, pixel, min(wp.tune.y, 128.0), exposure, prevExposure, f, L, scene, depth, prev, hz);
		hitWeight = hit.a;
		refl = mix(refl, hit.rgb, hit.a);
	}
#endif
	float3 glint = f.sunColor.rgb * min(shadeGgxSpec(n, v, f.lightDirWorld.xyz, 0.03), 40.0) * smoothstep(0.15, 0.85, float(shadow)) * open
		* (1.0 - hitWeight) * (f.lightDirWorld.w > 0.5 ? 1.0 : 0.3);
	float3 front = radiance * alpha * (1.0 - fres) + refl * fres + glint * 2.0 * wp.tune.z;
	float outA = alpha + (1.0 - alpha) * fres;
	return float4(front / max(outA, 1e-3), outA);
}

static inline float2 shadeWaterFlowDir(float3 dpx, float3 dpy, float2 duvx, float2 duvy) {
	float2 a = dpx.xz, b = dpy.xz;
	float det = a.x * b.y - a.y * b.x;
	if (abs(det) < 1e-12) return 0.0;
	float2 g = float2(duvx.y * b.y - duvy.y * a.y, -duvx.y * b.x + duvy.y * a.x) / det;
	float l = length(g);
	return l > 1e-6 ? g / l : float2(0.0);
}

#endif
