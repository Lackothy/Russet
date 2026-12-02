// Modified for Russet: a cap at or above the refresh rate doesn't fight a display that holds frames to its refreshes (interval).
package mcopt.metal;

import com.mojang.blaze3d.platform.Monitor;
import net.minecraft.client.Minecraft;

public final class FrameWait {
	public static final boolean ENABLED = Boolean.parseBoolean(System.getProperty("mcopt.preciseLimiter", "true"));
	public static final boolean VSYNC_LIMITER = Boolean.getBoolean("mcopt.metal.vsyncLimiter");
	private static final double VSYNC_MIN_PACE = parseMinPace();

	private static double parseMinPace() {
		String raw = System.getProperty("mcopt.metal.vsyncMinPace");
		if (raw == null || raw.isBlank()) return 0.0;
		try {
			double v = Double.parseDouble(raw.trim());
			return v > 0.0 ? Math.min(v, 0.99) : 0.0;
		} catch (NumberFormatException e) {
			return 0.0;
		}
	}

	private static boolean vsyncDirect;
	private static int vsyncRefreshHz;
	private static boolean presentedVsync;
	private static long lastVsyncEndNs;

	private static volatile boolean displayHolds;
	private static float refreshRate;
	private static long refreshCheckedAt;

	private FrameWait() {
	}

	static void displayHolds(boolean holds) {
		displayHolds = holds;
	}

	public static long interval(int limit) {
		long interval = 1_000_000_000L / limit;
		if (!displayHolds) return interval;
		float refresh = refreshRate();
		return refresh > 0 && limit >= refresh * 0.95f ? interval * 9 / 10 : interval;
	}

	private static float refreshRate() {
		long now = System.nanoTime();
		if (refreshCheckedAt == 0 || now - refreshCheckedAt > 1_000_000_000L) {
			refreshCheckedAt = now;
			try {
				Monitor monitor = Minecraft.getInstance().getWindow().findBestMonitor();
				refreshRate = monitor == null ? 0 : monitor.currentMode().getRefreshRate();
			} catch (RuntimeException e) {
				refreshRate = 0;
			}
		}
		return refreshRate;
	}

	static void setVsync(boolean direct, int refreshHz) {
		if (vsyncDirect != direct || vsyncRefreshHz != (direct ? refreshHz : 0)) lastVsyncEndNs = 0;
		vsyncDirect = direct;
		vsyncRefreshHz = direct ? refreshHz : 0;
		if (!direct) presentedVsync = false;
	}

	static void markPresentedVsync(boolean presented) {
		presentedVsync = presented;
	}

	static boolean isVsyncDirect() {
		return vsyncDirect;
	}

	public static boolean skipForVsync(int framerateLimit) {
		return VSYNC_LIMITER && vsyncDirect && presentedVsync && vsyncRefreshHz > 0 && framerateLimit >= vsyncRefreshHz;
	}

	static void paceVsync() {
		if (!vsyncDirect || !presentedVsync || vsyncRefreshHz <= 0 || VSYNC_MIN_PACE <= 0.0) {
			lastVsyncEndNs = 0;
			return;
		}
		long now = System.nanoTime();
		long minPeriod = (long) (1_000_000_000.0 * VSYNC_MIN_PACE / vsyncRefreshHz);
		if (lastVsyncEndNs != 0) {
			long remaining = (lastVsyncEndNs + minPeriod) - now;
			if (remaining > 0 && remaining < minPeriod) {
				Native.sleepPrecise(remaining);
				now = System.nanoTime();
			}
		}
		lastVsyncEndNs = now;
	}

	public static void onLimiterEnd(long nowNs) {
		if (vsyncDirect) lastVsyncEndNs = nowNs;
	}

	public static void sleep(long nanos) {
		Native.sleepPrecise(nanos);
	}
}
