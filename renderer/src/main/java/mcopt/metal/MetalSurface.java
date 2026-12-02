// Modified for Russet: vsync is always on (FIFO is the only present mode offered), the pacer is off unless asked for,
// FrameWait is told when the display holds frames to its refreshes, and XDR output is only with the shaders on at start (the
// layer is made once).
package mcopt.metal;

import com.mojang.renderpearl.api.device.GpuSurface;
import com.mojang.renderpearl.api.textures.GpuTextureView;
import com.mojang.renderpearl.backend.api.CommandEncoderBackend;
import com.mojang.renderpearl.backend.api.GpuSurfaceBackend;
import java.util.Collection;
import java.util.List;
import org.lwjgl.sdl.SDLMetal;

final class MetalSurface implements GpuSurfaceBackend {
	private static final boolean PACE = Boolean.getBoolean("mcopt.metal.pace");
	private static final double PACE_MARGIN_S = Double.parseDouble(System.getProperty("mcopt.metal.paceMarginMs", "2")) / 1000;
	private static final int DRAWABLES = Integer.getInteger("mcopt.metal.drawables", 0);
	private static final boolean PACE_SYNC = Boolean.getBoolean("mcopt.metal.paceSync");
	static final boolean PACE_ADAPT = Boolean.getBoolean("mcopt.metal.paceAdapt");
	private static final boolean PACE_FOLLOW = Boolean.getBoolean("mcopt.metal.paceFollow");
	private static final boolean VSYNC_DIRECT = Boolean.getBoolean("mcopt.metal.vsyncDirect");
	private static final double PACE_MIN_RATIO = parseNonNegDouble("mcopt.metal.paceMinRatio");
	private static final boolean PRESENT_FRESH_ACQUIRE = Boolean.getBoolean("mcopt.metal.presentFreshAcquire");

	private static double parseNonNegDouble(String key) {
		String raw = System.getProperty(key);
		if (raw == null || raw.isBlank()) return 0.0;
		try {
			double v = Double.parseDouble(raw.trim());
			return v > 0.0 ? Math.min(v, 1.0) : 0.0;
		} catch (NumberFormatException e) {
			return 0.0;
		}
	}
	private boolean paced, vsync;
	private int loggedDisplay, paceFrames, refreshFrames;
	private final long ctx;
	private final MetalEncoder encoder;
	private final long view;
	private final long layer;

	MetalSurface(long ctx, MetalEncoder encoder, long window) {
		this.ctx = ctx;
		this.encoder = encoder;
		this.view = SDLMetal.SDL_Metal_CreateView(window);
		this.layer = SDLMetal.SDL_Metal_GetLayer(this.view);
	}

	@Override
	public void configure(GpuSurface.Configuration config) {
		boolean vsync = config.presentMode() == GpuSurface.PresentMode.FIFO;
		this.vsync = vsync;
		this.paced = !vsync && PACE;
		boolean sync = vsync || PACE_SYNC && this.paced;
		FrameWait.displayHolds(!this.paced);
		if (PACE_ADAPT) Native.paceAdapt(this.paced ? 1 : 0);
		if (PACE_FOLLOW) Native.paceFollow(1);
		if (PACE_MIN_RATIO > 0.0) Native.paceMinRatio(this.paced ? PACE_MIN_RATIO : 0.0);
		if (PRESENT_FRESH_ACQUIRE) Native.presentFreshAcquire(1);
		if (mcopt.metal.shade.Shade.AT_START) mcopt.metal.shade.dims.ShadeXdr.configure(this.layer);
		Native.layerConfigure(this.ctx, this.layer, config.width(), config.height(), (sync ? 1 : 0) | DRAWABLES << 8);
		boolean directVsync = vsync && VSYNC_DIRECT;
		FrameWait.setVsync(directVsync, directVsync ? Native.layerRefreshHz(this.layer) : 0);
	}

	@Override
	public boolean isSuboptimal() {
		return false;
	}

	@Override
	public void acquireNextTexture() {
		FrameWait.markPresentedVsync(false);
	}

	@Override
	public void blitFromTexture(CommandEncoderBackend commandEncoder, GpuTextureView textureView) {
		if (mcopt.metal.rec.Rec.ON) mcopt.metal.rec.Rec.frame(this.encoder, textureView);
		boolean directVsync = this.vsync && VSYNC_DIRECT;
		if (directVsync && (this.refreshFrames++ & 255) == 0) {
			int hz = Native.layerRefreshHz(this.layer);
			if (hz > 0) FrameWait.setVsync(true, hz);
		}
		if (this.paced && PACE_FOLLOW && (this.paceFrames++ & 255) == 0) {
			int display = Native.paceDisplay();
			if (display != 0 && display != this.loggedDisplay) {
				System.out.println("[mcopt] metal: frames paced to the refreshes of display " + Integer.toUnsignedString(display));
				this.loggedDisplay = display;
			}
		}
		long t0 = WaitStats.ON ? System.nanoTime() : 0;
		if (this.paced && !Native.pace(PACE_MARGIN_S)) {
			if (WaitStats.ON) WaitStats.wait(WaitStats.PACE, System.nanoTime() - t0, 0);
			return;
		}
		long t1 = WaitStats.ON ? System.nanoTime() : 0;
		if (WaitStats.ON && this.paced) WaitStats.wait(WaitStats.PACE, t1 - t0, 0);
		if (MetalEncoder.PRESENT_ACQUIRE && !directVsync) {
			this.encoder.presentAcquire(this.layer, textureView);
			return;
		}
		MetalEvents.Operation event = MetalEvents.begin("nextDrawable", -1, 0);
		long drawable;
		try {
			drawable = Native.layerNext(this.layer);
		} finally {
			MetalEvents.end(event);
		}
		if (WaitStats.ON) WaitStats.wait(WaitStats.DRAWABLE, System.nanoTime() - t1, 0);
		if (drawable == 0) return;
		this.encoder.presentTexture(drawable, textureView, directVsync);
		this.encoder.afterGpuFinishes(() -> Native.release(drawable));
		if (directVsync) FrameWait.markPresentedVsync(true);
	}

	@Override
	public void present() {
		if (this.vsync && VSYNC_DIRECT) FrameWait.paceVsync();
	}

	@Override
	public Collection<GpuSurface.PresentMode> supportedPresentModes() {
		// Russet: vsync is always on with Metal, whatever the option says (Minecraft falls back to FIFO when IMMEDIATE and
		// MAILBOX aren't offered). Vsync off stuttered at a steady frame rate on the Air, in a window and fullscreen, through
		// mcopt's pacer and three tries of Russet's (see CLAUDE.md), and a 60 Hz screen shows 60 frames either way.
		return List.of(GpuSurface.PresentMode.FIFO);
	}

	@Override
	public void close() {
		FrameWait.displayHolds(false);
		FrameWait.setVsync(false, 0);
		SDLMetal.SDL_Metal_DestroyView(this.view);
	}
}
