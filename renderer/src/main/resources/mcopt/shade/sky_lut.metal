// Modified for Russet: the clear day sky keeps the upper sky's blue down to the horizon (ShadeLook user2.z); the Soft look's sky.
// Copyright 2026 mcopt-shade contributors
//
// Licensed under the Apache License, Version 2.0 (the "License"); you may not use this file except in compliance with the
// License. You may obtain a copy of the License at http://www.apache.org/licenses/LICENSE-2.0. Unless required by applicable
// law or agreed to in writing, software distributed under the License is distributed on an "AS IS" BASIS, WITHOUT WARRANTIES
// OR CONDITIONS OF ANY KIND, either express or implied. See the License for the specific language governing permissions and
// limitations under the License.
//
// The sky-view LUT pass (mcshade.m, mc_shade_lut_render): once per frame, before the sky draws, the atmosphere's radiance for
// every texel's direction (shade_common.metal: shadeLutDirection, shadeSkyRadiance) into a SHADE_LUT_W x SHADE_LUT_H
// RGBA16Float target (with the art layer's golden-hour gain, ShadeLook at buffer(17)). 10k pixels of the 8-sample scattering integral instead of 6 million: ~0.01 ms instead of ~3 ms at
// 3024x1964. Loaded after shade_common.metal.

struct ShadeLutOut { float4 position [[position]]; };

vertex ShadeLutOut shade_lut_vs(uint vid [[vertex_id]]) {
	ShadeLutOut out;
	out.position = float4(vid == 1 ? 3.0 : -1.0, vid == 2 ? 3.0 : -1.0, 0.0, 1.0);
	return out;
}

fragment half4 shade_lut_fs(ShadeLutOut in [[stage_in]], constant ShadeFrame &f [[buffer(16)]], constant ShadeLook &L [[buffer(17)]]) {
	float2 uv = (in.position.xy - 0.5) / float2(SHADE_LUT_W - 1, SHADE_LUT_H - 1);
	float3 transmittance;
	float3 dir = shadeLutDirection(uv, f);
	if (shadeSoft(L)) return half4(half3(min(shadeSoftSky(dir, f, L), 60000.0)), 1.0h); // Russet: the Soft look's (shade_soft.metal)
	bool art = L.skyGoldH.w > 0.5;
	float3 sky = shadeSkyRadiance(art ? shadeSunsetStretch(dir, f.sunDirWorld.xyz, f.sunDirWorld.w, f.weather.x) : dir, f, transmittance, art);
	float2 hz = dir.xz, sz = f.sunDirWorld.xz;
	float toward = dot(hz, hz) > 1e-8 && dot(sz, sz) > 1e-8 ? dot(normalize(hz), normalize(sz)) * 0.5 + 0.5 : 0.5;
	float3 gain = mix(L.skyGoldH.rgb, L.skyGoldZ.rgb, smoothstep(0.02, 0.55, abs(dir.y)));
	gain = mix(float3(1.0), max(gain, 0.0), art ? 0.15 + 0.85 * toward * toward : 0.55 + 0.45 * toward);
	sky *= gain;
	float rose = L.skyGoldZ.w;
	if (rose > 0.0 && dir.y > 0.03) {
		float up = smoothstep(0.08, 0.6, dir.y);
		float3 tint = mix(float3(1.6, 1.0, 0.6), float3(1.6, 0.88, 0.86), up);
		tint /= dot(tint, float3(0.2126, 0.7152, 0.0722));
		float l = dot(sky, float3(0.2126, 0.7152, 0.0722));
		float w = rose * (0.55 + 0.45 * toward) * (1.0 - 0.3 * smoothstep(0.55, 1.0, dir.y)) * smoothstep(0.03, 0.2, dir.y);
		sky = mix(sky, l * tint, w);
	}
	// Russet: the clear day sky keeps the upper sky's blue down to the horizon (L.user2.z, user.horizonBlue, 0 = as released).
	// Single scattering whitens the last few degrees into a grey band, which every far view showed, and the terrain's fog fades
	// into this sky. The colour is the sky's 30 degrees up at the same azimuth, at this texel's luminance; less toward the sun.
	float blue = L.user2.z * smoothstep(0.05, 0.3, f.sunDirWorld.w) * (1.0 - f.weather.x);
	if (blue > 0.0) {
		float2 a = dot(hz, hz) > 1e-8 ? normalize(hz) : float2(1.0, 0.0);
		float3 tr;
		float3 ref = shadeSkyRadiance(float3(a.x * 0.866, 0.5, a.y * 0.866), f, tr);
		float3 lw = float3(0.2126, 0.7152, 0.0722);
		float3 hue = ref * (dot(sky, lw) / max(dot(ref, lw), 1e-9));
		float sun = pow(saturate(dot(dir, f.sunDirWorld.xyz)), 6.0);
		float w = blue * (1.0 - smoothstep(0.0, 0.5, max(dir.y, 0.0))) * (1.0 - 0.7 * sun);
		sky = mix(sky, hue, w);
	}
	return half4(half3(min(sky, 60000.0)), 1.0h);
}
