package dev.minigames.music;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.util.ArrayDeque;

import org.lwjgl.openal.AL;
import org.lwjgl.openal.AL10;
import org.lwjgl.openal.ALC10;
import org.lwjgl.openal.ALCapabilities;
import org.lwjgl.openal.EXTThreadLocalContext;
import org.lwjgl.system.MemoryUtil;

/**
 * Streams music through Minecraft's own OpenAL device: one source of our own with a few queued buffers.
 * It plays on whatever output the player picked in Minecraft's sound settings, and Minecraft's master
 * volume (the OpenAL listener's gain) applies to it like any other sound.
 */
final class AlOutput implements MusicPlayer.Output {
	/** Minecraft's OpenAL context, read on the game thread so the music thread can use it too. */
	record Context(long threadContext, ALCapabilities caps) {
		/** Null when Minecraft has no sound (no device, or the sound engine failed). */
		static Context capture() {
			try {
				ALCapabilities caps = AL.getCapabilities();
				long thread = 0;
				try {
					thread = EXTThreadLocalContext.alcGetThreadContext();
				} catch (Throwable ignored) {
					// no thread-local contexts: the process-wide one is what Minecraft uses
				}
				if (thread == 0 && ALC10.alcGetCurrentContext() == 0) return null;
				return new Context(thread, caps);
			} catch (Throwable e) {
				return null;
			}
		}
	}

	/** Frames per buffer (about 0.1 s) and buffers queued at most (about half a second). */
	private static final int FRAMES = 4096, BUFFERS = 5;

	private final int source;
	private final int format, rate, frameBytes;
	private final ArrayDeque<Integer> free = new ArrayDeque<>();
	/** Frames in each queued buffer, oldest first. */
	private final ArrayDeque<Integer> queuedFrames = new ArrayDeque<>();
	private final ByteBuffer staging;
	private final int[] all = new int[BUFFERS];
	private volatile boolean halted, started;

	AlOutput(Context ctx, int rate, int channels) throws IOException {
		if (ctx.threadContext() != 0) {
			// Minecraft keeps its context per thread: share it with this one
			EXTThreadLocalContext.alcSetThreadContext(ctx.threadContext());
			AL.setCurrentThread(ctx.caps());
		}
		this.rate = rate;
		this.format = channels == 2 ? AL10.AL_FORMAT_STEREO16 : AL10.AL_FORMAT_MONO16;
		this.frameBytes = channels * 2;
		AL10.alGetError();
		source = AL10.alGenSources();
		check("no free sound source");
		AL10.alGenBuffers(all);
		if (AL10.alGetError() != AL10.AL_NO_ERROR) {
			AL10.alDeleteSources(source);
			throw new IOException("no sound buffers");
		}
		for (int b : all) free.add(b);
		// plain stereo music: no position, no distance falloff
		AL10.alSourcei(source, AL10.AL_SOURCE_RELATIVE, AL10.AL_TRUE);
		AL10.alSource3f(source, AL10.AL_POSITION, 0, 0, 0);
		AL10.alSourcef(source, AL10.AL_ROLLOFF_FACTOR, 0);
		AL10.alSourcef(source, AL10.AL_GAIN, 1f);
		staging = MemoryUtil.memAlloc(FRAMES * frameBytes);
	}

	private static void check(String what) throws IOException {
		int err = AL10.alGetError();
		if (err != AL10.AL_NO_ERROR) throw new IOException(what + " (OpenAL error " + err + ")");
	}

	/** Takes back the buffers that have finished playing. */
	private synchronized void reclaim() {
		int done = AL10.alGetSourcei(source, AL10.AL_BUFFERS_PROCESSED);
		for (int i = 0; i < done; i++) {
			int b = AL10.alSourceUnqueueBuffers(source);
			if (b == 0) break;
			free.add(b);
			queuedFrames.poll();
		}
	}

	@Override
	public void write(byte[] pcm, int len) throws IOException {
		int at = 0;
		while (at < len && !halted) {
			int n = Math.min(len - at, staging.remaining());
			staging.put(pcm, at, n);
			at += n;
			if (!staging.hasRemaining()) submit();
		}
	}

	/** Queues the staging buffer, waiting for a free OpenAL buffer first. */
	private void submit() throws IOException {
		staging.flip();
		int frames = staging.remaining() / frameBytes;
		if (frames == 0) {
			staging.clear();
			return;
		}
		Integer buf;
		while (true) {
			if (halted) {
				staging.clear();
				return;
			}
			reclaim();
			synchronized (this) {
				buf = free.poll();
			}
			if (buf != null) break;
			try {
				Thread.sleep(15);
			} catch (InterruptedException e) {
				staging.clear();
				return;
			}
		}
		synchronized (this) {
			AL10.alBufferData(buf, format, staging, rate);
			AL10.alSourceQueueBuffers(source, buf);
			queuedFrames.add(frames);
			check("couldn't queue music");
			// start again after running dry (a slow download)
			if (started && AL10.alGetSourcei(source, AL10.AL_SOURCE_STATE) != AL10.AL_PLAYING) AL10.alSourcePlay(source);
		}
		staging.clear();
	}

	@Override
	public synchronized long buffered() {
		long n = 0;
		for (int f : queuedFrames) n += f;
		// the oldest buffer is partly played: count what's left of it
		Integer first = queuedFrames.peek();
		if (first != null) n -= Math.min(first, AL10.alGetSourcei(source, AL11_SAMPLE_OFFSET));
		return n + staging.position() / frameBytes;
	}

	/** AL_SAMPLE_OFFSET (OpenAL 1.1): frames played in the buffer that's playing now. */
	private static final int AL11_SAMPLE_OFFSET = 0x1025;

	@Override
	public void start() {
		started = true;
	}

	@Override
	public void halt() {
		halted = true;
		synchronized (this) {
			AL10.alSourceStop(source);
		}
	}

	@Override
	public void drain() throws InterruptedException {
		try {
			submit();
		} catch (IOException ignored) {
			return;
		}
		while (!halted) {
			synchronized (this) {
				if (AL10.alGetSourcei(source, AL10.AL_SOURCE_STATE) != AL10.AL_PLAYING) return;
			}
			Thread.sleep(50);
		}
	}

	@Override
	public synchronized void close() {
		AL10.alSourceStop(source);
		AL10.alSourcei(source, AL10.AL_BUFFER, 0);
		AL10.alDeleteSources(source);
		AL10.alDeleteBuffers(all);
		AL10.alGetError();
		MemoryUtil.memFree(staging);
	}

	@Override
	public boolean followsMaster() {
		return true;
	}
}
