package dev.minigames.music;

import java.io.BufferedInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URI;

import javax.sound.sampled.AudioFormat;
import javax.sound.sampled.AudioSystem;
import javax.sound.sampled.SourceDataLine;

import dev.minigames.MinigamesClient;
import dev.minigames.MinigamesConfig;

/**
 * Plays the shared song. Each song downloads from the relay (GET /music/&lt;id&gt;.ogg on the relay's own
 * port) on a background thread, is decoded as it arrives, and goes out through Minecraft's own OpenAL
 * device (Java Sound if that fails). Everyone plays
 * from the same start time, so a player who joins mid-song skips ahead to where everyone else is.
 */
public final class MusicPlayer {
	/** Further behind than this (a slow download, a hitch) and the player jumps ahead to catch up. */
	private static final long MAX_BEHIND_MS = 600;

	private static Worker current;

	private MusicPlayer() {
	}

	/** Starts, keeps or stops playback to match the relay's song and the Settings. Game thread. */
	static synchronized void sync(MusicState s) {
		MinigamesConfig cfg = MinigamesClient.config();
		MusicState.Track now = s.now();
		if (!cfg.musicOn || now == null || !"ready".equals(now.state())) {
			stop();
			return;
		}
		if (current != null && current.id.equals(now.id()) && current.isAlive()) return;
		stop();
		String host = MinigamesClient.connection().host();
		int port = MinigamesClient.connection().port();
		if (host == null || host.isBlank()) return;
		String h = host.contains(":") && !host.startsWith("[") ? "[" + host + "]" : host; // IPv6
		long startWall = System.currentTimeMillis() - s.position();
		current = new Worker(now.id(), "http://" + h + ":" + port + "/music/" + now.id() + ".ogg", startWall, AlOutput.Context.capture());
		current.start();
	}

	public static synchronized void stop() {
		if (current != null) {
			current.cancel();
			current = null;
		}
	}

	/** True while a song is coming out of the speakers. */
	public static synchronized boolean playing() {
		return current != null && current.isAlive() && current.started;
	}

	/** The music volume slider, 0..1 (squared: the slider feels even from quiet to loud). */
	static float musicGain() {
		MinigamesConfig cfg = MinigamesClient.config();
		float v = Math.max(0, Math.min(100, cfg.musicVolume)) / 100f;
		return v * v;
	}

	/** Where decoded audio goes: Minecraft's own OpenAL device, or Java Sound if that can't be used. */
	interface Output {
		/** Blocks while the output's buffer is full. */
		void write(byte[] pcm, int len) throws IOException;

		/** Frames written but not heard yet. */
		long buffered();

		void start();

		/** Stops at once, dropping what's buffered (any thread). */
		void halt();

		/** Waits until everything written has played. */
		void drain() throws InterruptedException;

		void close();

		/** True if this output applies Minecraft's master volume itself. */
		boolean followsMaster();
	}

	/** Java Sound: the fallback (some PCs have no Java Sound line at all). */
	private static final class JavaSoundOutput implements Output {
		private final SourceDataLine line;
		private final int frameBytes;

		JavaSoundOutput(int rate, int channels) throws Exception {
			AudioFormat f = new AudioFormat(rate, 16, channels, true, false);
			line = AudioSystem.getSourceDataLine(f);
			line.open(f, rate * channels * 2 / 3); // about a third of a second buffered
			frameBytes = channels * 2;
		}

		public void write(byte[] pcm, int len) {
			line.write(pcm, 0, len);
		}

		public long buffered() {
			return (line.getBufferSize() - line.available()) / frameBytes;
		}

		public void start() {
			line.start();
		}

		public void halt() {
			line.stop();
			line.flush();
		}

		public void drain() {
			line.drain();
		}

		public void close() {
			line.close();
		}

		public boolean followsMaster() {
			return false;
		}
	}

	private static final class Worker extends Thread implements OggVorbisReader.Sink {
		final String id;
		private final String url;
		/** Wall-clock time when the song's first sample plays for everyone. */
		private final long startWall;
		private final AlOutput.Context al;
		private volatile boolean cancelled;
		volatile boolean started;
		private volatile Output line;
		private volatile HttpURLConnection conn;
		private int rate, channels;
		/** Frames decoded so far (played or skipped). */
		private long decoded;
		private byte[] out = new byte[0];

		Worker(String id, String url, long startWall, AlOutput.Context al) {
			super("Gamblin Time music");
			setDaemon(true);
			this.id = id;
			this.url = url;
			this.startWall = startWall;
			this.al = al;
		}

		void cancel() {
			cancelled = true;
			Output l = line;
			if (l != null) l.halt();
			HttpURLConnection c = conn;
			if (c != null) c.disconnect();
			interrupt();
		}

		@Override
		public void run() {
			try {
				HttpURLConnection c = (HttpURLConnection) URI.create(url).toURL().openConnection();
				conn = c;
				c.setConnectTimeout(10_000);
				c.setReadTimeout(30_000);
				c.setRequestProperty("User-Agent", "GamblinTime");
				if (c.getResponseCode() != 200) throw new IOException("relay answered " + c.getResponseCode());
				try (InputStream in = new BufferedInputStream(c.getInputStream(), 64 * 1024)) {
					OggVorbisReader.decode(in, this);
				}
				Output l = line;
				if (l != null && !cancelled) l.drain();
			} catch (Exception e) {
				if (!cancelled) MinigamesClient.LOGGER.warn("Gamblin Time music: couldn't play {}: {}", id, e.toString());
			} finally {
				Output l = line;
				line = null;
				if (l != null) l.close();
			}
		}

		@Override
		public void format(int rate, int channels) throws IOException {
			this.rate = rate;
			this.channels = Math.min(2, channels);
			// Minecraft's own sound device first: it's the one the player picked, and it always works
			if (al != null) {
				try {
					line = new AlOutput(al, rate, this.channels);
					return;
				} catch (Exception e) {
					MinigamesClient.LOGGER.warn("Gamblin Time music: Minecraft's sound device can't take it ({}), trying Java Sound", e.toString());
				}
			}
			try {
				line = new JavaSoundOutput(rate, this.channels);
			} catch (Exception e) {
				throw new IOException("no audio output: " + e.getMessage(), e);
			}
		}

		/** Frames into the song that everyone is at right now. */
		private long targetFrame() {
			return (System.currentTimeMillis() - startWall) * rate / 1000;
		}

		@Override
		public boolean pcm(float[][] pcm, int[] index, int samples) throws IOException {
			if (cancelled) return false;
			long target = targetFrame();
			int skip = 0;
			if (!started) {
				// joining mid-song: throw away what everyone has already heard
				if (decoded + samples <= target) {
					decoded += samples;
					return true;
				}
				if (target < 0) {
					// the song starts in a moment: wait for it
					try {
						Thread.sleep(-target * 1000 / rate);
					} catch (InterruptedException e) {
						return false;
					}
				} else {
					skip = (int) Math.max(0, target - decoded);
				}
				started = true;
				line.start();
			} else {
				// fell behind (download stall)? jump to where everyone is
				long played = decoded - bufferedFrames();
				if (target - played > MAX_BEHIND_MS * rate / 1000) {
					skip = (int) Math.min(samples, target - played);
				}
			}
			decoded += samples;
			int n = samples - skip;
			if (n <= 0) return true;
			int bytes = n * channels * 2;
			if (out.length < bytes) out = new byte[bytes];
			Output l0 = line;
			float g = musicGain() * (l0 != null && l0.followsMaster() ? 1f : dev.minigames.mc.Mc.masterVolume());
			int o = 0;
			for (int i = skip; i < samples; i++) {
				for (int ch = 0; ch < channels; ch++) {
					float v = pcm[ch][index[ch] + i] * g;
					int s = Math.round(Math.max(-1f, Math.min(1f, v)) * 32767f);
					out[o++] = (byte) s;
					out[o++] = (byte) (s >> 8);
				}
			}
			Output l = line;
			if (l == null || cancelled) return false;
			l.write(out, 0, o);
			return !cancelled;
		}

		private long bufferedFrames() {
			Output l = line;
			return l == null ? 0 : l.buffered();
		}
	}
}
