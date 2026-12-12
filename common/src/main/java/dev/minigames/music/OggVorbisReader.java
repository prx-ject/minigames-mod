package dev.minigames.music;

import java.io.IOException;
import java.io.InputStream;

import com.jcraft.jorbis.Block;
import com.jcraft.jorbis.Comment;
import com.jcraft.jorbis.DspState;
import com.jcraft.jorbis.Info;
import com.jcraft.jogg.Packet;
import com.jcraft.jogg.Page;
import com.jcraft.jogg.StreamState;
import com.jcraft.jogg.SyncState;

/**
 * Decodes an Ogg Vorbis stream as it downloads, with JOrbis (the decoder Minecraft itself ships for its
 * sounds, so the mod adds nothing to the jar for it). The relay turns every song into Ogg Vorbis first.
 */
public final class OggVorbisReader {
	/** Receives decoded audio: pcm[channel][index[channel] + i] for i below samples, from -1 to 1. */
	public interface Sink {
		/** Called once the stream's format is known. */
		void format(int rate, int channels) throws IOException;

		/** Returns false to stop decoding. */
		boolean pcm(float[][] pcm, int[] index, int samples) throws IOException;
	}

	private static final int CHUNK = 8192;

	private OggVorbisReader() {
	}

	/** Decodes the whole stream into sink. Returns normally at the end of the stream or when sink says stop. */
	public static void decode(InputStream in, Sink sink) throws IOException {
		SyncState oy = new SyncState();
		StreamState os = new StreamState();
		Page og = new Page();
		Packet op = new Packet();
		Info vi = new Info();
		Comment vc = new Comment();
		DspState vd = new DspState();
		Block vb = new Block(vd);
		oy.init();
		try {
			// the first page holds the identification header
			if (!fill(oy, in) || oy.pageout(og) != 1) throw new IOException("Not an Ogg stream");
			os.init(og.serialno());
			vi.init();
			vc.init();
			if (os.pagein(og) < 0 || os.packetout(op) != 1 || vi.synthesis_headerin(vc, op) < 0) {
				throw new IOException("Not Vorbis audio");
			}
			// then the comment and codebook headers
			int headers = 0;
			while (headers < 2) {
				int result = oy.pageout(og);
				if (result == 0) {
					if (!fill(oy, in)) throw new IOException("The stream ended in its headers");
					continue;
				}
				if (result < 0) continue;
				os.pagein(og);
				while (headers < 2) {
					result = os.packetout(op);
					if (result == 0) break;
					if (result < 0) throw new IOException("Broken Vorbis header");
					vi.synthesis_headerin(vc, op);
					headers++;
				}
			}
			sink.format(vi.rate, vi.channels);
			vd.synthesis_init(vi);
			vb.init(vd);

			float[][][] pcmOut = new float[1][][];
			int[] index = new int[vi.channels];
			boolean eos = false;
			while (!eos) {
				int result = oy.pageout(og);
				if (result == 0) {
					if (!fill(oy, in)) break;
					continue;
				}
				if (result < 0) continue; // a gap in the data: carry on with the next page
				os.pagein(og);
				while (true) {
					result = os.packetout(op);
					if (result == 0) break;
					if (result < 0) continue;
					if (vb.synthesis(op) == 0) vd.synthesis_blockin(vb);
					int samples;
					while ((samples = vd.synthesis_pcmout(pcmOut, index)) > 0) {
						if (!sink.pcm(pcmOut[0], index, samples)) return;
						vd.synthesis_read(samples);
					}
				}
				if (og.eos() != 0) eos = true;
			}
		} finally {
			os.clear();
			vb.clear();
			vd.clear();
			vi.clear();
			oy.clear();
		}
	}

	/** Reads the next chunk into the sync buffer. False at the end of the stream. */
	private static boolean fill(SyncState oy, InputStream in) throws IOException {
		int at = oy.buffer(CHUNK);
		int n = in.read(oy.data, at, CHUNK);
		if (n <= 0) return false;
		oy.wrote(n);
		return true;
	}
}
