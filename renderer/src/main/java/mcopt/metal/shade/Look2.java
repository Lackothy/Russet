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

public final class Look2 {
	public static final String KEY = "mcopt.shade.look2";
	public static final float[] SKY_GAIN = {1f, 1f, 1f};
	public static volatile float blueHour;

	private Look2() {
	}

	public static boolean on() {
		return Live.b(KEY, true);
	}

	public static float k(String item) {
		return on() ? Live.f(KEY + "." + item, 1f, 0f, 3f) : 0f;
	}

	public static float v(String name, float def, float min, float max) {
		return Live.f(KEY + "." + name, def, min, max);
	}

	public static void chroma(float[] c, float gamma) {
		ShadeLook.gradeLight(c, gamma, 1f);
	}

	/**
	 * The low sun's pink-gold tint (multiplier, luminance-neutral) at sin(sun elevation) sunY, times strength s: a rose-gold with
	 * less green than red and blue, in from about -13 to 35 degrees of sun, strongest near 10. Constants adapted from Photon Shaders
	 * by Benjamin Stott ("sixthsurge"), MIT License, commit 26c2906e (full text: LICENSES/MIT-Photon.txt):
	 * include/lighting/colors/light_color.glsl get_sun_tint (morning_evening_tint and its sqr(pulse(sun_dir.y, 0.17, 0.40)) weight).
	 */
	public static void sunTint(float sunY, float s, float[] out) {
		float p = Math.max(0f, 1f - Math.abs(sunY - v("tintCentre", 0.17f, -0.2f, 0.6f)) / v("tintWidth", 0.40f, 0.05f, 1f));
		float w = Math.min(p * p * s, 1.5f);
		float r = 1.05f, g = 0.84f, b = 0.93f, l = 0.2126f * r + 0.7152f * g + 0.0722f * b;
		out[0] = 1f + (r / l - 1f) * w;
		out[1] = 1f + (g / l - 1f) * w;
		out[2] = 1f + (b / l - 1f) * w;
	}
}
