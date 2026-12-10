package dev.minigames.chat;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Set;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

import com.mojang.blaze3d.platform.NativeImage;

import dev.minigames.MinigamesClient;
import dev.minigames.mc.Gfx;

/**
 * Downloads, decodes and caches GIFs for the chat. Downloads only from https KLIPY links the relay
 * handed out, on background threads with timeouts and size caps; frames are composited by
 * {@link GifDecoder}, packed into one texture per GIF off the render thread, and uploaded on it.
 * Least recently used GIFs are freed once the cache is over its budget, and everything is freed when
 * the menu closes. Render thread only, except where noted.
 */
public final class GifCache {
	public enum Phase { LOADING, READY, FAILED }

	private static final int FULL_MAX_BYTES = 8 * 1024 * 1024;
	private static final int PREVIEW_MAX_BYTES = 1024 * 1024;
	private static final int MAX_FRAMES = 120;
	private static final int FULL_MAX_PX = 200;
	/** Picker cells are small, so their previews are kept smaller still. */
	private static final int PREVIEW_MAX_PX = 96;
	private static final int ATLAS_MAX = 4096;
	/** Texture memory kept before old GIFs are freed. */
	private static final long BUDGET_BYTES = 160L * 1024 * 1024;
	private static final int MAX_ENTRIES = 72;

	/** One GIF at one size. Fields written by the worker are guarded by the entry's lock. */
	public static final class Entry {
		final String url;
		final boolean preview;
		volatile Phase phase = Phase.LOADING;
		// set by the worker
		private NativeImage pending;
		private boolean dead;
		// render thread
		private dev.minigames.mc.Tex texture;
		private int frameW, frameH, cols, texW, texH;
		private int[] delays;
		private int totalMs;
		private long bytes;
		private long startedAt;
		/** Last frame it was asked for; GIFs on screen right now are never freed. */
		private long lastUsed;

		Entry(String url, boolean preview) {
			this.url = url;
			this.preview = preview;
		}

		public Phase phase() {
			return phase;
		}

		public int width() {
			return frameW;
		}

		public int height() {
			return frameH;
		}
	}

	private static final Map<String, Entry> ENTRIES = new LinkedHashMap<>(32, 0.75f, true);
	private static final ExecutorService POOL = new ThreadPoolExecutor(2, 2, 30, TimeUnit.SECONDS, new LinkedBlockingQueue<>(), r -> {
		Thread t = new Thread(r, "Minigames GIF loader");
		t.setDaemon(true);
		t.setPriority(Thread.MIN_PRIORITY);
		return t;
	});
	private static final HttpClient HTTP = HttpClient.newBuilder()
			.connectTimeout(Duration.ofSeconds(6))
			.followRedirects(HttpClient.Redirect.NEVER) // a redirect could leave klipy.com
			.build();
	private static final ScheduledExecutorService WATCHDOG = Executors.newSingleThreadScheduledExecutor(r -> {
		Thread t = new Thread(r, "Minigames GIF timeout");
		t.setDaemon(true);
		return t;
	});
	private static long usedBytes;

	static {
		((ThreadPoolExecutor) POOL).allowCoreThreadTimeOut(true);
	}

	private GifCache() {
	}

	/** Hosts players may link pictures from in chat (besides Klipy); big sites only, so links can't collect IPs. */
	private static final Set<String> IMAGE_HOSTS = Set.of("i.imgur.com", "cdn.discordapp.com", "media.discordapp.net");
	private static final String[] IMAGE_HOST_SUFFIXES = {".tenor.com", ".giphy.com", ".klipy.com"};

	/** A direct https link to a .gif, .png or .jpg on one of the image hosts above. */
	public static boolean imageLinkAllowed(String url) {
		if (url == null || url.isEmpty() || url.length() > 600) return false;
		try {
			URI u = new URI(url);
			String host = u.getHost(), path = u.getPath();
			if (!"https".equalsIgnoreCase(u.getScheme()) || host == null || path == null || u.getRawUserInfo() != null) return false;
			if (u.getPort() != -1 && u.getPort() != 443) return false;
			host = host.toLowerCase(Locale.ROOT);
			boolean ok = IMAGE_HOSTS.contains(host) || allowedUrl(url);
			for (String s : IMAGE_HOST_SUFFIXES) ok |= host.endsWith(s);
			return ok && path.toLowerCase(Locale.ROOT).matches(".*\\.(gif|png|jpe?g)");
		} catch (Exception e) {
			return false;
		}
	}

	/** Only https links on klipy.com or its subdomains, with no login part or odd port. */
	public static boolean allowedUrl(String url) {
		if (url == null || url.isEmpty() || url.length() > 2048) return false;
		try {
			URI u = new URI(url);
			String host = u.getHost();
			if (!"https".equalsIgnoreCase(u.getScheme()) || host == null || u.getRawUserInfo() != null) return false;
			if (u.getPort() != -1 && u.getPort() != 443) return false;
			host = host.toLowerCase(Locale.ROOT);
			return host.equals("klipy.com") || host.endsWith(".klipy.com");
		} catch (Exception e) {
			return false;
		}
	}

	/** The cached GIF for this link, starting its download if it's new. */
	public static Entry get(ChatState.Media media, boolean preview) {
		String key = (preview ? "p:" : "f:") + media.url();
		Entry e = ENTRIES.get(key);
		if (e == null) {
			e = new Entry(media.url(), preview);
			ENTRIES.put(key, e);
			if (!allowedUrl(media.url()) && !imageLinkAllowed(media.url())) {
				e.phase = Phase.FAILED;
			} else {
				Entry job = e;
				POOL.execute(() -> load(job));
			}
		}
		e.lastUsed = MinigamesClient.now();
		upload(e);
		return e;
	}

	/**
	 * Draws the GIF into (x, y, w, h). Animated by frame delays unless animate is false (first frame).
	 * Returns false if there's nothing to draw yet (loading or failed).
	 */
	public static boolean draw(Gfx g, Entry e, int x, int y, int w, int h, boolean animate) {
		return draw(g, e, x, y, w, h, animate, false);
	}

	/** Like draw, but crop: fills the box, cutting off the sides (or top and bottom) that don't fit. */
	public static boolean drawCropped(Gfx g, Entry e, int x, int y, int w, int h, boolean animate) {
		return draw(g, e, x, y, w, h, animate, true);
	}

	/** Drops a failed GIF so the next get() tries again. */
	public static void retry(ChatState.Media media, boolean preview) {
		Entry e = ENTRIES.get((preview ? "p:" : "f:") + media.url());
		if (e != null && e.phase == Phase.FAILED) {
			ENTRIES.remove((preview ? "p:" : "f:") + media.url());
			kill(e);
		}
	}

	private static boolean draw(Gfx g, Entry e, int x, int y, int w, int h, boolean animate, boolean crop) {
		if (e.texture == null) return false;
		int frame = 0;
		if (animate && e.delays.length > 1 && e.totalMs > 0) {
			long t = (MinigamesClient.now() - e.startedAt) % e.totalMs;
			for (int i = 0; i < e.delays.length; i++) {
				t -= e.delays[i];
				if (t < 0) {
					frame = i;
					break;
				}
			}
		}
		float fx = (frame % e.cols) * e.frameW, fy = (frame / e.cols) * e.frameH;
		float sw = e.frameW, sh = e.frameH;
		if (crop && w > 0 && h > 0) {
			float box = w / (float) h, img = sw / sh;
			if (img > box) {
				float cut = sw - sh * box;
				fx += cut / 2;
				sw -= cut;
			} else {
				float cut = sh - sw / box;
				fy += cut / 2;
				sh -= cut;
			}
		}
		float u0 = fx / e.texW, u1 = (fx + sw) / e.texW;
		float v0 = fy / e.texH, v1 = (fy + sh) / e.texH;
		g.blit(e.texture, x, y, x + w, y + h, u0, u1, v0, v1);
		return true;
	}

	/** Frees every GIF texture (the menu closed). Downloads still running are dropped when they finish. */
	public static void clear() {
		// the GIF playing on the HUD stays (see GifHud)
		String keep = dev.minigames.ui.GifHud.currentUrl();
		var it = ENTRIES.values().iterator();
		while (it.hasNext()) {
			Entry e = it.next();
			if (!e.preview && e.url.equals(keep)) continue;
			kill(e);
			it.remove();
		}
	}

	private static void kill(Entry e) {
		synchronized (e) {
			e.dead = true;
			if (e.pending != null) {
				e.pending.close();
				e.pending = null;
			}
		}
		if (e.texture != null) {
			// this frame's GUI may already refer to the texture: free it on the next tick, after it's drawn
			dev.minigames.mc.Tex tex = e.texture;
			MinigamesClient.runLater(0, tex::close);
			e.texture = null;
			usedBytes -= e.bytes;
		}
	}

	/** Moves a finished decode onto the GPU (render thread), then trims the cache. */
	private static void upload(Entry e) {
		NativeImage img;
		synchronized (e) {
			img = e.pending;
			e.pending = null;
		}
		if (img == null) return;
		try {
			e.texture = dev.minigames.mc.Tex.of("minigames gif", img);
			e.startedAt = MinigamesClient.now();
			usedBytes += e.bytes;
			e.phase = Phase.READY;
		} catch (Throwable t) {
			img.close();
			e.phase = Phase.FAILED;
			MinigamesClient.LOGGER.warn("Minigames: couldn't upload a GIF", t);
		}
		trim(e);
	}

	private static void trim(Entry keep) {
		Iterator<Map.Entry<String, Entry>> it = ENTRIES.entrySet().iterator();
		long now = MinigamesClient.now();
		while ((usedBytes > BUDGET_BYTES || ENTRIES.size() > MAX_ENTRIES) && it.hasNext()) {
			Entry e = it.next().getValue();
			if (e == keep || e.phase == Phase.LOADING || now - e.lastUsed < 1000) continue;
			it.remove();
			kill(e);
		}
	}

	// ----- worker thread -----

	private static void load(Entry e) {
		NativeImage img = null;
		try {
			if (isDead(e)) return;
			byte[] data = download(e.url, e.preview ? PREVIEW_MAX_BYTES : FULL_MAX_BYTES);
			if (isDead(e)) return;
			GifDecoder.Result r = GifDecoder.decode(data, MAX_FRAMES, e.preview ? PREVIEW_MAX_PX : FULL_MAX_PX);
			int n = r.frames().size();
			int cols = Math.max(1, Math.min(n, ATLAS_MAX / r.width()));
			int maxRows = Math.max(1, ATLAS_MAX / r.height());
			n = Math.min(n, cols * maxRows);
			int rows = (n + cols - 1) / cols;
			int texW = cols * r.width(), texH = rows * r.height();
			img = new NativeImage(texW, texH, true);
			for (int i = 0; i < n; i++) {
				int[] px = r.frames().get(i);
				int ox = (i % cols) * r.width(), oy = (i / cols) * r.height();
				for (int y = 0; y < r.height(); y++) {
					int row = y * r.width();
					for (int x = 0; x < r.width(); x++) {
						int c = px[row + x];
						dev.minigames.mc.Tex.setPixelARGB(img, ox + x, oy + y, c);
					}
				}
			}
			int[] delays = new int[n];
			int total = 0;
			for (int i = 0; i < n; i++) {
				delays[i] = r.delays()[i];
				total += delays[i];
			}
			synchronized (e) {
				if (e.dead) return;
				e.frameW = r.width();
				e.frameH = r.height();
				e.cols = cols;
				e.texW = texW;
				e.texH = texH;
				e.delays = delays;
				e.totalMs = total;
				e.bytes = (long) texW * texH * 4;
				e.pending = img;
				img = null;
			}
		} catch (Throwable t) {
			e.phase = Phase.FAILED;
			MinigamesClient.LOGGER.debug("Minigames: GIF {} failed: {}", e.url, t.toString());
		} finally {
			if (img != null) img.close();
		}
	}

	private static boolean isDead(Entry e) {
		synchronized (e) {
			return e.dead;
		}
	}

	private static byte[] download(String url, int cap) throws IOException, InterruptedException {
		HttpRequest req = HttpRequest.newBuilder(URI.create(url))
				.timeout(Duration.ofSeconds(12))
				.header("User-Agent", "Minigames-mod")
				.header("Accept", "image/gif, image/png, image/jpeg")
				.GET().build();
		HttpResponse<InputStream> res = HTTP.send(req, HttpResponse.BodyHandlers.ofInputStream());
		InputStream body = res.body();
		// the request timeout only covers the headers: close the body if it trickles in too slowly
		ScheduledFuture<?> watchdog = WATCHDOG.schedule(() -> {
			try {
				body.close();
			} catch (IOException ignored) {
			}
		}, 20, TimeUnit.SECONDS);
		try (InputStream in = body) {
			if (res.statusCode() != 200) throw new IOException("HTTP " + res.statusCode());
			long declared = res.headers().firstValueAsLong("content-length").orElse(-1);
			if (declared > cap) throw new IOException("GIF too big: " + declared + " bytes");
			ByteArrayOutputStream out = new ByteArrayOutputStream(declared > 0 ? (int) declared : 64 * 1024);
			byte[] buf = new byte[16 * 1024];
			int n;
			while ((n = in.read(buf)) > 0) {
				out.write(buf, 0, n);
				if (out.size() > cap) throw new IOException("GIF over " + cap + " bytes");
			}
			return out.toByteArray();
		} finally {
			watchdog.cancel(false);
		}
	}
}
