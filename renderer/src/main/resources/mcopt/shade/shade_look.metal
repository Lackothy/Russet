// Modified for Russet: user2.z, the day sky's blue down to the horizon; w, leaves' sun in the canopy's shadow; the Soft look
// (soft0..5, shadeSoft, its display transform and inverse).
// Copyright 2026 mcopt-shade contributors
//
// Licensed under the Apache License, Version 2.0 (the "License"); you may not use this file except in compliance with the
// License. You may obtain a copy of the License at http://www.apache.org/licenses/LICENSE-2.0. Unless required by applicable
// law or agreed to in writing, software distributed under the License is distributed on an "AS IS" BASIS, WITHOUT WARRANTIES
// OR CONDITIONS OF ANY KIND, either express or implied. See the License for the specific language governing permissions and
// limitations under the License.
//
// M2: the art layer and the GPU-written state every shaded pipeline (and every pipeline drawn into the HDR world target)
// can read, plus the display transform ("Shade Filmic") and its inverse. Self-contained (only metal_stdlib): it is
// prepended to shade_common.metal, and on its own to the game's pipelines when they draw into the HDR target (their
// display-referred colours are converted to scene-linear there, see shadeLdrToHdr).
//
//   buffer(17)  constant ShadeLook&   CPU-written per frame (mcopt.metal.shade.ShadeLook packs this exact layout, 1024 B)
//   buffer(18)  ShadeGpu              GPU-written (auto-exposure); read by the next frame
//
// HDR CONVENTION (mcopt.shade.hdr=true): the world renders into an RGBA16Float target holding PRE-EXPOSED linear Rec.709
// radiance (scene radiance x ShadeGpu.exposure.x). The final pass (shade_post.metal) applies bloom, Purkinje, vignette and
// shadeDisplay(), writing sRGB into the game's RGBA8 main target before the hand and the GUI.
#ifndef MCOPT_SHADE_LOOK
#define MCOPT_SHADE_LOOK
#include <metal_stdlib>
using namespace metal;

struct ShadeLook {
	float4x4 viewProjNoJitter;
	float4x4 prevViewProjNoJitter;
	float4x4 celestial;
	float4x4 cloudShadowVP;
	float4 sunGeom;
	float4 sunArt;
	float4 ambientArt;
	float4 bounce;
	float4 grade0;
	float4 grade1;
	float4 grade2;
	float4 grade3;
	float4 tonemap;
	float4 output;
	float4 bloom;
	float4 fogR;
	float4 fogM;
	float4 fogMisc;
	float4 vl;
	float4 wet;
	float4 wind;
	float4 clouds0;
	float4 clouds1;
	float4 waterShadow;
	float4 water;
	float4 waterAbs;
	float4 tintRect;
	float4 eye;
	float4 skyGoldH;
	float4 skyGoldZ;
	float4 night;
	float4 ssr;
	float4 clock2;
	float4 renderScale;
	float4 exposureCfg;
	float4 dimTint;
	float4 flash;
	float4 dt;
	int4 tier;
	float4 gradeIn[3];
	float4 gradeOut[3];
	float4 gradeInInv[3];
	float4 gradeOutInv[3];
	float4 exposureRef;
	float4 user0;
	float4 user1;
	float4 user2;
	float4 user3;         // 1072 x Natural lighting daylight strength 0..2 (0 = Current, 1 = original Natural), y signed normal strength (negative flips Y), z specular, w emission (0 without PBR)
	// Russet: the Soft look (tier.z 3, ShadeSoft.java, after Mellow's colours, light and fog), linear, before exposure
	float4 soft0;
	float4 soft1;
	float4 soft2;
	float4 soft3;
	float4 soft4;
	float4 soft5;
};

#define SHADE_FEATURE_HDR 1
#define SHADE_FEATURE_BLOOM 2
#define SHADE_FEATURE_AUTO_EXPOSURE 4
#define SHADE_FEATURE_PCSS 8
#define SHADE_FEATURE_STARS 16
#define SHADE_FEATURE_HAZE 32
#define SHADE_FEATURE_LIGHT_V2 64
#define SHADE_FEATURE_CLOUDS 4096

struct ShadeGpu {
	float4 sh[9];
	float4 sunAtCamera;
	float4 moonAtCamera;
	float4 exposure;
	float4 scene;
	uint histogram[64];
	uint xdrHot;
};

struct ShadeResources {
	texture2d<half> milkyWay;
	texture2d<half> prevScene;
	texture2d<half> scene;
	texture2d<half> bloom;
	texture2d<half> weatherNoise;
	texture2d<half> prevDepth;
	texture2d<half> shadowTint;
	texture2d<float> pbrNormal;
	texture2d<float> pbrSpecular;
	texture2d<half> reserved9;
	texture2d<half> reserved10;
	texture2d<half> aurora;
	texture2d<half> cloudShadow;
	texture2d<half> cloudDome;
	texture2d<half> cloudScreen;
	texture2d<half> reserved15;
};

static inline float shadeAirSky(constant ShadeLook &L) { return L.clock2.z > 0.5 ? L.clock2.y : 1.0; }
static inline bool shadeAirSmooth(constant ShadeLook &L) { return L.clock2.z > 0.5; }
static inline float shadeAirSun(constant ShadeLook &L) { return L.clock2.w; }

static inline float3 shadeSrgbToLinearExact(float3 c) {
	return select(pow((c + 0.055) / 1.055, 2.4), c / 12.92, c <= 0.04045);
}
static inline float3 shadeLinearToSrgbExact(float3 c) {
	return select(1.055 * pow(max(c, 0.0), 1.0 / 2.4) - 0.055, c * 12.92, c <= 0.0031308);
}

// ---- Russet: the Soft look's display transform (Mellow's: exposure, Uchimura's curve, gamma 2.2, vibrance 1.2) ------------
// Uchimura 2017, "HDR theory and practice", as written in glsl-tone-map (https://github.com/dmnsgn/glsl-tone-map, Copyright (C)
// 2019 Damien Seguin, MIT License) and used by Mellow (https://modrinth.com/shader/mellow, Copyright (c) 2026 TheCMK, MIT License),
// with Mellow's parameters; vibrance as Mellow's apply_vibrance. Licences: LICENSES/MIT-glsl-tone-map.txt, LICENSES/MIT-Mellow.txt.
static inline bool shadeSoft(constant ShadeLook &L) { return L.tier.z == 3; }

static inline float3 shadeUchimura(float3 x) {
	const float P = 1.0, a = 1.0, m = 0.22, l = 0.4, c = 1.33, b = 0.0;
	const float l0 = ((P - m) * l) / a, S0 = m + l0, S1 = m + a * l0, C2 = (a * P) / (P - S1), CP = -C2 / P;
	float3 w0 = 1.0 - smoothstep(0.0, m, x);
	float3 w2 = step(m + l0, x);
	float3 w1 = 1.0 - w0 - w2;
	float3 T = m * pow(max(x / m, 1e-9), float3(c)) + b;
	float3 S = P - (P - S1) * exp(CP * (x - S0));
	float3 Lin = m + a * (x - m);
	return T * w0 + Lin * w1 + S * w2;
}

static inline float3 shadeUchimuraInverse(float3 y) {
	float3 x = y;
	for (int i = 0; i < 4; i++) {
		float3 t = saturate(x / 0.22);
		float3 w0 = 1.0 - t * t * (3.0 - 2.0 * t);
		float3 T = 0.22 * pow(max(t, 1e-6), float3(1.33));
		float3 dT = 1.33 * pow(max(t, 1e-6), float3(0.33));
		float3 d = 1.0 + (dT - 1.0) * w0 - (T - x) * (6.0 * t * (1.0 - t) / 0.22);
		x = clamp(x - (x + (T - x) * w0 - y) / max(d, 0.05), 0.0, 0.22);
	}
	float3 shoulder = 0.532 - log(max((1.0 - y) / 0.468, 1e-6)) / 2.1367521;
	return select(select(y, x, y < 0.22), shoulder, y >= 0.532);
}

static inline float3 shadeSoftVibrance(float3 c, float k) {
	float mn = min(c.r, min(c.g, c.b)), mx = max(c.r, max(c.g, c.b));
	float sat = (1.0 - saturate(mx - mn)) * saturate(1.0 - mx) * dot(c, float3(0.299, 0.587, 0.114)) * 5.0;
	return mix(c, mix(float3((mn + mx) * 0.5), c, k), sat);
}

static inline float3 shadeSoftEncode(float3 x) {
	float3 y = saturate(shadeUchimura(max(x, 0.0)));
	return saturate(shadeSoftVibrance(pow(y, 1.0 / 2.2), 1.2));
}

static inline float3 shadeRows(const constant float4 *m, float3 c) {
	return float3(dot(m[0].xyz, c), dot(m[1].xyz, c), dot(m[2].xyz, c));
}

static inline float3 shadeLottes(float3 x, float4 t) {
	float3 xa = pow(max(x, 1e-7), float3(t.x));
	float3 xad = pow(max(x, 1e-7), float3(t.x * t.y));
	return xa / (xad * t.z + t.w);
}

static inline float3 shadeLottesInverse(float3 y, float4 t) {
	float a = t.x, d = t.y, b = t.z, beta = t.w;
	y = clamp(y, 0.0, 0.95 / (b * d));
	float3 u = (y * b * (1.0 - d) + y * beta) / (1.0 - y * b * d);
	for (int i = 0; i < 3; i++) {
		float3 ud = pow(max(u, 1e-9), float3(d));
		float3 g = u - y * (b * ud + beta);
		float3 dg = 1.0 - y * b * d * ud / max(u, 1e-9);
		u = max(u - g / max(dg, 0.05), 0.0);
	}
	return pow(u, float3(1.0 / a));
}

static inline float3 shadeDisplay(float3 x, constant ShadeLook &L) {
	if (shadeSoft(L)) return shadeSrgbToLinearExact(shadeSoftEncode(x)); // Russet: the Soft look (shadeFinalEncode applies sRGB's curve)
	float3 c = max(shadeRows(L.gradeIn, max(x, 0.0)), 0.0);
	c = min(shadeLottes(c, L.tonemap), L.output.x);
	float3 y = max(shadeRows(L.gradeOut, c), 0.0);
	return max(y * L.grade3.rgb + L.grade2.rgb, 0.0);
}

static inline float3 shadeLdrToHdr(float3 srgb, constant ShadeLook &L) {
	if (shadeSoft(L)) return shadeUchimuraInverse(min(pow(saturate(srgb), 2.2), 0.98)); // Russet: the Soft look (vibrance not undone)
	float3 y = shadeSrgbToLinearExact(saturate(srgb));
	y = (y - L.grade2.rgb) / max(L.grade3.rgb, 1e-3);
	y = clamp(shadeRows(L.gradeOutInv, max(y, 0.0)), 0.0, L.output.w);
	float3 c = shadeLottesInverse(y, L.tonemap);
	return max(shadeRows(L.gradeInInv, c), 0.0);
}
static inline half4 shadeLdrToHdr(half4 c, constant ShadeLook &L) { return half4(half3(min(shadeLdrToHdr(float3(c.rgb), L), 60000.0)), c.a); }
static inline float4 shadeLdrToHdr(float4 c, constant ShadeLook &L) { return float4(shadeLdrToHdr(c.rgb, L), c.a); }

#endif
