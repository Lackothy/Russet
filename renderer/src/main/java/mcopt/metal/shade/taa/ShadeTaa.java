// Modified for Russet: the dynamic resolution aims no higher than the screen's refresh rate, and starts over in the preset's range
// when the preset changes while the game runs (reread).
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
package mcopt.metal.shade.taa;

import com.mojang.blaze3d.pipeline.MainTarget;
import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.renderpearl.frontend.FrontendCommandEncoder;
import java.nio.ByteBuffer;
import mcopt.metal.MetalBridge;
import mcopt.metal.shade.Shade;
import mcopt.metal.shade.ShadeMsl;
import net.minecraft.client.Minecraft;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.joml.Matrix4fc;
import org.jspecify.annotations.Nullable;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.system.MemoryUtil;

public final class ShadeTaa {
	public static final boolean ON = Shade.INSTALLED && TaaConfig.ENABLED;
	private static final double TELEPORT = 8;
	private static final long GAP_NANOS = 500_000_000L;
	private static final int PARAMS = 352;

	private static @Nullable ShadeTaa instance;
	private static boolean failed;
	private static boolean hdrInput = mcopt.metal.shade.ShadeConfig.HDR;
	private static final boolean FIXED_FOR_DH = mcopt.metal.DhCompat.loaded();
	private static volatile DynamicResolution DRS = new DynamicResolution(TaaConfig.SCALE, TaaConfig.SCALE_MIN, TaaConfig.SCALE_MAX, TaaConfig.DRS_FPS);
	private static boolean drsLast = TaaConfig.DRS;

	private final Object encoder;
	private final long ctx, enc, taa;
	private final RenderTarget world = new MainTarget(1, 1);
	private @Nullable RenderTarget output;
	private int outWidth, outHeight, allocWidth, allocHeight, width, height;
	private float scale = TaaConfig.SCALE;
	private float allocScale = 1f;

	private static float wantedDhScale(int outHeight) {
		float chosen = mcopt.metal.shade.ShadeResolution.scale(outHeight);
		return chosen > 0f ? chosen : TaaConfig.SCALE;
	}
	private int frame;
	private float jitterX, jitterY;
	private boolean jittered, swapped, reset = true;
	private final Matrix4f viewProj = new Matrix4f(), invViewProj = new Matrix4f(), prevViewProj = new Matrix4f(), reprojection = new Matrix4f();
	private final Matrix4f scratchMat = new Matrix4f(), scratchProj = new Matrix4f();
	private final org.joml.Matrix4d combinedD = new org.joml.Matrix4d(), invD = new org.joml.Matrix4d();
	private final Matrix4f combined = new Matrix4f();
	private @Nullable Vec3 position, prevPosition;
	private @Nullable Object level;
	private long lastResolve;
	private float lastLogged;
	private float historyRescale = 1f;

	private ShadeTaa(Object encoder, long taa) {
		this.encoder = encoder;
		this.ctx = MetalBridge.ctx(encoder);
		this.enc = MetalBridge.enc(encoder);
		this.taa = taa;
	}

	public static boolean failed() {
		return failed;
	}

	public static @Nullable ShadeTaa current() {
		return failed ? null : instance;
	}

	public boolean lastAuto() {
		return this.lastAuto;
	}

	private boolean lastAuto;
	private int refresh, refreshFrames;

	public int outWidth() {
		return this.outWidth;
	}

	public int outHeight() {
		return this.outHeight;
	}

	public static @Nullable ShadeTaa get() {
		if (!ON || instance != null || failed) return instance;
		Object encoder = MetalBridge.encoder(((FrontendCommandEncoder) RenderSystem.getDevice().createCommandEncoder()).backend());
		if (encoder == null) {
			failed = true;
			return null;
		}
		ByteBuffer source = MemoryUtil.memUTF8(TaaConfig.source());
		try (MemoryStack stack = MemoryStack.stackPush()) {
			long err = stack.nmalloc(1, 4096);
			mcopt.metal.shade.ShadeRobust.maybeFail("taa");
			long t0 = mcopt.metal.shade.ShadeCompile.now();
			long taa = TaaNative.create(MetalBridge.ctx(encoder), MemoryUtil.memAddress(source), (hdrInput ? 1 : 0) | (TaaConfig.LOSSY ? 2 : 0) | (TaaConfig.DEBUG != 0 ? 4 : 0), err, 4096);
			mcopt.metal.shade.ShadeCompile.setup("TAAU", t0);
			if (taa == 0) throw new IllegalStateException(MemoryUtil.memUTF8(err));
			instance = new ShadeTaa(encoder, taa);
			System.out.println("[mcopt] shade: TAA on, " + TaaConfig.describe()
				+ (TaaConfig.DRS && DynamicResolution.hold() ? String.format(java.util.Locale.ROOT, "; hold controller (M3.3), floor %.2f on performance/balanced", DynamicResolution.HOLD_FLOOR) : "")
				+ (FIXED_FOR_DH ? "; Distant Horizons loaded: fixed scale " + TaaConfig.SCALE + " (no dynamic resolution)" : ""));
			if (hdrInput && TaaConfig.DEBUG != 0) System.out.println("[mcopt] shade: mcopt.shade.taaDebug=" + TaaConfig.DEBUG + " ignored: its views exist only without HDR (mcopt.shade.hdr=false)");
		} catch (Throwable e) {
			failed = true;
			System.out.println("[mcopt] shade: TAA setup failed, rendering without it: " + e);
		} finally {
			MemoryUtil.memFree(source);
		}
		return instance;
	}

	public static void setHdrInput(boolean hdr) {
		if (instance != null && hdr != hdrInput) throw new IllegalStateException("ShadeTaa.setHdrInput after setup");
		hdrInput = hdr;
	}

	/** Russet: a new preset's range (TaaConfig.reread): the controller starts over in it at its start scale. */
	static void reread() {
		DRS = new DynamicResolution(TaaConfig.SCALE, TaaConfig.SCALE_MIN, TaaConfig.SCALE_MAX, TaaConfig.DRS_FPS);
		drsLast = TaaConfig.DRS;
	}

	public static void gpuFrame(double start, double end) {
		DRS.frame(start, end);
	}

	public void jitter(Matrix4f projection) {
		this.jittered = false;
		if (this.outWidth == 0) return;
		float chosen = mcopt.metal.shade.ShadeResolution.scale(this.outHeight);
		this.lastAuto = chosen <= 0f;
		boolean drs = TaaConfig.drs();
		if (drs && !drsLast) DRS.restart(TaaConfig.SCALE);
		drsLast = drs;
		if (this.refreshFrames++ % 240 == 0) {
			com.mojang.blaze3d.platform.Monitor monitor = Minecraft.getInstance().getWindow().findBestMonitor();
			this.refresh = monitor != null ? Math.round(monitor.currentMode().getRefreshRate()) : 0;
		}
		DRS.retarget(this.refresh > 0 ? Math.min(TaaConfig.drsFps(), this.refresh) : TaaConfig.drsFps());
		if (chosen > 0f) this.scale = FIXED_FOR_DH ? Math.min(chosen, this.allocScale) : chosen;
		else if (drs && !FIXED_FOR_DH) {
			float paused = pausedScale();
			if (paused > 0f) {
				DRS.restart(TaaConfig.SCALE);
				this.scale = paused;
			} else {
				if (System.getProperty("mcopt.shade.drs.restart") != null) {
					System.clearProperty("mcopt.shade.drs.restart");
					DRS.restart(TaaConfig.SCALE);
				}
				Minecraft mc = Minecraft.getInstance();
				var screen = mc.gui.screen();
				boolean pauseDrs = !mc.isWindowActive()
					|| (mcopt.metal.shade.Live.b("mcopt.shade.drsPauseMenu", true)
						&& (mc.isPaused() || (screen != null && !(screen instanceof net.minecraft.client.gui.screens.ChatScreen))));
				DRS.setPaused(pauseDrs);
				this.scale = pauseDrs ? DRS.scale() : DRS.update();
			}
		} else this.scale = FIXED_FOR_DH ? Math.min(TaaConfig.SCALE, this.allocScale) : TaaConfig.SCALE;
		this.updateSize();
		int phases = Math.clamp(Math.round(8 / (this.scale * this.scale)), 8, 32);
		this.frame = this.frame % phases + 1;
		this.jitterX = halton(this.frame, 2) - 0.5f;
		this.jitterY = halton(this.frame, 3) - 0.5f;
		this.scratchMat.translation(2 * this.jitterX / this.width, 2 * this.jitterY / this.height, 0).mul(projection, projection);
		this.jittered = true;
	}

	private static float pausedScale() {
		String v = System.getProperty("mcopt.shade.drs.pause");
		if (v == null || v.equalsIgnoreCase("false")) return 0f;
		if (v.equalsIgnoreCase("true")) return TaaConfig.SCALE;
		try {
			return Math.clamp(Float.parseFloat(v.trim()), 0.4f, 1f);
		} catch (NumberFormatException e) {
			return 0f;
		}
	}

	private void updateSize() {
		this.width = Math.clamp(Math.round(this.outWidth * this.scale), 1, this.allocWidth);
		this.height = Math.clamp(Math.round(this.outHeight * this.scale), 1, this.allocHeight);
		if (TaaConfig.DRS_LOG && this.scale != this.lastLogged) {
			this.lastLogged = this.scale;
			System.out.println(String.format("[mcopt] shade: render scale %.3f (%dx%d), GPU %.2f ms/frame", this.scale, this.width, this.height, DRS.averageMs()));
		}
	}

	public RenderTarget beginWorld(RenderTarget mainTarget) {
		int[] o = mcopt.metal.shade.ShadeOutput.size(mainTarget.width, mainTarget.height);
		float dhWant = FIXED_FOR_DH ? wantedDhScale(o[1]) : 0f;
		if (o[0] != this.outWidth || o[1] != this.outHeight || (FIXED_FOR_DH && dhWant != this.allocScale)) {
			if (FIXED_FOR_DH) this.scale = dhWant;
			this.resize(o[0], o[1]);
		}
		if (!this.jittered) this.updateSize();
		MetalBridge.setSubRect(this.encoder, this.world.getColorTexture(), this.world.getDepthTexture(),
			this.width < this.allocWidth || this.height < this.allocHeight ? this.width : 0, this.height);
		this.swapped = true;
		this.output = mainTarget;
		return this.world;
	}

	private void resize(int outWidth, int outHeight) {
		this.outWidth = outWidth;
		this.outHeight = outHeight;
		float allocScale = FIXED_FOR_DH ? this.scale : 1f;
		this.allocScale = allocScale;
		this.allocWidth = Math.max(1, Math.round(this.outWidth * allocScale));
		this.allocHeight = Math.max(1, Math.round(this.outHeight * allocScale));
		this.world.resize(this.allocWidth, this.allocHeight);
		Minecraft.getInstance().levelRenderer.resize(this.allocWidth, this.allocHeight);
		TaaNative.resize(this.taa, this.ctx, this.outWidth, this.outHeight);
		this.updateSize();
		this.reset = true;
		System.out.println(String.format("[mcopt] shade: TAA %dx%d -> %dx%d (world targets %dx%d)", this.width, this.height, this.outWidth, this.outHeight,
			this.allocWidth, this.allocHeight));
	}

	public @Nullable RenderTarget outputTarget() {
		return this.output;
	}

	public boolean outputScaled() {
		RenderTarget o = this.output;
		return o != null && (this.outWidth != o.width || this.outHeight != o.height);
	}

	public int allocWidth() {
		return this.allocWidth;
	}

	public int allocHeight() {
		return this.allocHeight;
	}

	public long resolveHdr(long color, long depth) {
		this.resolveTextures(color, depth, 0, 0, 0f);
		return this.history();
	}

	public void setHistoryRescale(float rescale) {
		this.historyRescale = rescale > 0 && Float.isFinite(rescale) ? rescale : 1f;
	}

	public boolean still() {
		return this.still;
	}

	private boolean still;

	public boolean swapped() {
		return this.swapped;
	}

	public int width(int full) {
		return this.swapped ? this.width : full;
	}

	public int height(int full) {
		return this.swapped ? this.height : full;
	}

	public float jitterNdcX() {
		return this.jittered ? 2 * this.jitterX / this.width : 0;
	}

	public float jitterNdcY() {
		return this.jittered ? 2 * this.jitterY / this.height : 0;
	}

	public float mipScale() {
		return TaaConfig.MIP_BIAS && this.swapped ? this.scale : 1f;
	}

	public float scale() {
		return this.scale;
	}

	public void camera(Matrix4fc projection, Matrix4fc viewRotation, Vec3 position) {
		if (!this.swapped) return;
		Matrix4f p = this.scratchProj.set(projection);
		if (this.jittered) this.scratchMat.translation(-2 * this.jitterX / this.width, -2 * this.jitterY / this.height, 0).mul(p, p);
		p.mul(viewRotation, this.viewProj);
		this.position = position;
		if (ShadeMotion.ON) {
			this.motion.update(position, this.viewProj);
			this.motion.upload(this.taa);
		}
	}

	private final ShadeMotion motion = new ShadeMotion();

	public int movers() {
		return this.motion.count;
	}

	public void resolve(RenderTarget mainTarget) {
		MetalBridge.flushClear(this.encoder, this.world.getColorTexture());
		MetalBridge.flushClear(this.encoder, this.world.getDepthTexture());
		MetalBridge.dropPendingClear(this.encoder, mainTarget.getColorTexture());
		this.resolveTextures(MetalBridge.textureHandle(this.world.getColorTexture()), MetalBridge.textureHandle(this.world.getDepthTexture()), 0,
			MetalBridge.textureHandle(mainTarget.getColorTexture()), TaaConfig.sharpen(this.scale));
	}

	public void resolveTextures(long color, long depth, long reactive, long dst, float sharpen) {
		this.swapped = false;
		MetalBridge.setSubRect(this.encoder, null, null, 0, 0);
		long now = System.nanoTime();
		Object level = Minecraft.getInstance().level;
		boolean cut = this.reset || this.position == null || this.prevPosition == null || level != this.level || now - this.lastResolve > GAP_NANOS
			|| this.position.distanceTo(this.prevPosition) > TELEPORT
			|| Boolean.getBoolean("mcopt.shade.taa.cut");
		boolean still = false;
		if (cut) {
			this.reprojection.set(this.viewProj);
		} else {
			Vec3 d = this.position.subtract(this.prevPosition);
			this.prevViewProj.translate((float) d.x, (float) d.y, (float) d.z, this.reprojection);
			still = d.lengthSqr() < 1e-8 && this.reprojection.equals(this.viewProj, 1e-6f);
		}
		this.still = still;
		this.viewProj.invert(this.invViewProj);
		try (MemoryStack stack = MemoryStack.stackPush()) {
			long p = stack.nmalloc(16, PARAMS);
			this.invViewProj.getToAddress(p);
			this.reprojection.getToAddress(p + 64);
			Matrix4f m = this.viewProj;
			put4(p + 128, m.m03(), m.m13(), m.m23(), m.m33());
			put4(p + 144, this.width, this.height, TaaConfig.flickerHold(), TaaConfig.flickerHoldSensitivity());
			put4(p + 160, this.outWidth, this.outHeight, 1f / this.outWidth, 1f / this.outHeight);
			put4(p + 176, this.jittered ? this.jitterX : 0, this.jittered ? this.jitterY : 0, (float) this.width / this.outWidth, (float) this.height / this.outHeight);
			put4(p + 192, TaaConfig.alphaMin(), TaaConfig.clipGamma(still), 32, cut ? 1f : (still ? (this.motion.count == 0 ? -1f : -2f) : 0f));
			put4(p + 208, this.historyRescale, TaaConfig.boostFrom(), reactive != 0 ? 0.85f : 0f, TaaConfig.DEBUG);
			put4(p + 224, sharpen, TaaConfig.motionAlpha(), TaaConfig.antiFlicker(), TaaConfig.floorCentre());
			this.combinedD.set(this.reprojection).mul(this.invD.set(this.invViewProj));
			this.combined.set(this.combinedD).getToAddress(p + 240);
			float[] ln = mcopt.metal.shade.ShadeFoliage.leafNow(), lp = mcopt.metal.shade.ShadeFoliage.leafPrev();
			boolean leaf = !cut && mcopt.metal.shade.ShadeConfig.HDR_FORMAT == 115 && mcopt.metal.shade.Live.f("mcopt.shade.taa.leafMotion", 1f, 0f, 1f) > 0.5f
				&& this.position != null;
			put4(p + 304, ln[0], ln[1], ln[2], ln[3]);
			put4(p + 320, lp[0], lp[1], lp[2], lp[3]);
			put4(p + 336, leaf ? mod1024(this.position.x) : 0f, leaf ? mod1024(this.position.y) : 0f, leaf ? mod1024(this.position.z) : 0f, leaf ? 1f : 0f);
			TaaNative.resolve(this.enc, this.taa, color, depth, reactive, dst, p, PARAMS);
		}
		this.prevViewProj.set(this.viewProj);
		this.prevPosition = this.position;
		this.level = level;
		this.lastResolve = now;
		this.reset = false;
	}

	private static float mod1024(double v) {
		return (float) (v - 1024.0 * Math.floor(v / 1024.0));
	}

	public void endFrame() {
		if (!this.swapped) return;
		this.swapped = false;
		MetalBridge.setSubRect(this.encoder, null, null, 0, 0);
		this.reset = true;
	}

	public boolean historyValid() {
		return !this.reset;
	}

	public long history() {
		return TaaNative.history(this.taa);
	}

	public long historyDepth() {
		return TaaNative.historyDepth(this.taa);
	}

	private static void put4(long at, float x, float y, float z, float w) {
		MemoryUtil.memPutFloat(at, x);
		MemoryUtil.memPutFloat(at + 4, y);
		MemoryUtil.memPutFloat(at + 8, z);
		MemoryUtil.memPutFloat(at + 12, w);
	}

	private static float halton(int index, int base) {
		float result = 0, f = 1;
		for (int i = index; i > 0; i /= base) {
			f /= base;
			result += f * (i % base);
		}
		return result;
	}
}
