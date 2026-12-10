package dev.minigames.chat;

import java.awt.AlphaComposite;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;

import javax.imageio.ImageIO;
import javax.imageio.ImageReader;
import javax.imageio.metadata.IIOMetadata;
import javax.imageio.metadata.IIOMetadataNode;
import javax.imageio.stream.ImageInputStream;

import org.w3c.dom.Node;

/**
 * Decodes an animated GIF into full composited frames with javax.imageio: each frame is drawn at its
 * offset over the previous result, transparency kept, and the GIF disposal methods (leave, restore
 * to background, restore to previous) applied before the next frame. Frames are scaled down to fit
 * maxSize. Pure Java, no Minecraft classes, so it can be tested headless.
 */
public final class GifDecoder {
	/** Composited frames, ARGB row by row, all width x height; delays in milliseconds. */
	public record Result(int width, int height, List<int[]> frames, int[] delays) {
		public int totalMs() {
			int t = 0;
			for (int d : delays) t += d;
			return t;
		}
	}

	/** Refuse GIFs whose canvas is bigger than this (pixels), before allocating it. */
	private static final int MAX_CANVAS_PIXELS = 2048 * 2048;

	private GifDecoder() {
	}

	public static Result decode(byte[] data, int maxFrames, int maxSize) throws IOException {
		boolean gif = data.length >= 4 && data[0] == 'G' && data[1] == 'I' && data[2] == 'F' && data[3] == '8';
		if (!gif) return decodeStill(data, maxSize);
		Iterator<ImageReader> readers = ImageIO.getImageReadersByFormatName("gif");
		if (!readers.hasNext()) throw new IOException("No GIF reader");
		ImageReader reader = readers.next();
		try (ImageInputStream in = ImageIO.createImageInputStream(new ByteArrayInputStream(data))) {
			if (in == null) throw new IOException("Can't read GIF");
			reader.setInput(in, false, false);

			int sw = 0, sh = 0;
			IIOMetadata sm = reader.getStreamMetadata();
			if (sm != null) {
				Node lsd = child(sm.getAsTree("javax_imageio_gif_stream_1.0"), "LogicalScreenDescriptor");
				if (lsd != null) {
					sw = intAttr(lsd, "logicalScreenWidth", 0);
					sh = intAttr(lsd, "logicalScreenHeight", 0);
				}
			}

			BufferedImage canvas = null;
			List<int[]> frames = new ArrayList<>();
			List<Integer> delays = new ArrayList<>();
			int outW = 0, outH = 0;
			for (int i = 0; i < maxFrames; i++) {
				BufferedImage frame;
				IIOMetadata meta;
				try {
					frame = reader.read(i);
					meta = reader.getImageMetadata(i);
				} catch (IndexOutOfBoundsException end) {
					break;
				} catch (IOException | RuntimeException broken) {
					if (frames.isEmpty()) throw broken instanceof IOException io ? io : new IOException(broken);
					break; // a truncated GIF: keep the frames we have
				}
				Node root = meta.getAsTree("javax_imageio_gif_image_1.0");
				Node desc = child(root, "ImageDescriptor");
				Node gce = child(root, "GraphicControlExtension");
				int fx = desc == null ? 0 : intAttr(desc, "imageLeftPosition", 0);
				int fy = desc == null ? 0 : intAttr(desc, "imageTopPosition", 0);
				int fw = frame.getWidth(), fh = frame.getHeight();
				String disposal = gce == null ? "none" : attr(gce, "disposalMethod", "none");
				int delay = gce == null ? 0 : intAttr(gce, "delayTime", 0) * 10;

				if (canvas == null) {
					// a missing or too small logical screen: grow it to hold the first frame
					int cw = Math.max(sw, fx + fw), ch = Math.max(sh, fy + fh);
					if (cw <= 0 || ch <= 0 || (long) cw * ch > MAX_CANVAS_PIXELS) throw new IOException("GIF too large: " + cw + "x" + ch);
					canvas = new BufferedImage(cw, ch, BufferedImage.TYPE_INT_ARGB);
					float s = Math.min(1f, maxSize / (float) Math.max(cw, ch));
					outW = Math.max(1, Math.round(cw * s));
					outH = Math.max(1, Math.round(ch * s));
				}

				BufferedImage before = disposal.equals("restoreToPrevious") ? copy(canvas) : null;
				Graphics2D g = canvas.createGraphics();
				g.setComposite(AlphaComposite.SrcOver);
				g.drawImage(frame, fx, fy, null);
				g.dispose();

				frames.add(pixels(scale(canvas, outW, outH)));
				// browsers treat 0 and 10 ms as "as fast as possible", which they play at 100 ms
				delays.add(delay < 20 ? 100 : delay);

				// dispose of this frame before the next one is drawn
				if (disposal.equals("restoreToBackgroundColor")) {
					Graphics2D c = canvas.createGraphics();
					c.setComposite(AlphaComposite.Clear);
					c.fillRect(fx, fy, fw, fh);
					c.dispose();
				} else if (before != null) {
					canvas = before;
				}
			}
			if (frames.isEmpty()) throw new IOException("GIF has no frames");
			int[] d = new int[delays.size()];
			for (int i = 0; i < d.length; i++) d[i] = delays.get(i);
			return new Result(outW, outH, frames, d);
		} finally {
			reader.dispose();
		}
	}

	/** A PNG or JPEG picture: one frame, scaled to fit maxSize. The size is checked before it's decoded. */
	private static Result decodeStill(byte[] data, int maxSize) throws IOException {
		try (ImageInputStream in = ImageIO.createImageInputStream(new ByteArrayInputStream(data))) {
			if (in == null) throw new IOException("Can't read image");
			Iterator<ImageReader> readers = ImageIO.getImageReaders(in);
			if (!readers.hasNext()) throw new IOException("Not a picture");
			ImageReader reader = readers.next();
			String format = reader.getFormatName().toLowerCase(java.util.Locale.ROOT);
			if (!format.equals("png") && !format.equals("jpeg") && !format.equals("jpg")) {
				reader.dispose();
				throw new IOException("Unsupported picture: " + format);
			}
			try {
				reader.setInput(in, true, true);
				int w = reader.getWidth(0), h = reader.getHeight(0);
				if (w <= 0 || h <= 0 || (long) w * h > MAX_CANVAS_PIXELS * 4L) throw new IOException("Picture too large: " + w + "x" + h);
				BufferedImage raw = reader.read(0);
				BufferedImage src = new BufferedImage(w, h, BufferedImage.TYPE_INT_ARGB);
				Graphics2D g = src.createGraphics();
				g.drawImage(raw, 0, 0, null);
				g.dispose();
				float s = Math.min(1f, maxSize / (float) Math.max(w, h));
				int ow = Math.max(1, Math.round(w * s)), oh = Math.max(1, Math.round(h * s));
				List<int[]> frames = new ArrayList<>();
				frames.add(pixels(scale(src, ow, oh)));
				return new Result(ow, oh, frames, new int[] {0});
			} finally {
				reader.dispose();
			}
		}
	}

	private static BufferedImage copy(BufferedImage src) {
		BufferedImage out = new BufferedImage(src.getWidth(), src.getHeight(), BufferedImage.TYPE_INT_ARGB);
		Graphics2D g = out.createGraphics();
		g.setComposite(AlphaComposite.Src);
		g.drawImage(src, 0, 0, null);
		g.dispose();
		return out;
	}

	/** Scales down in halving steps so big reductions stay smooth. */
	private static BufferedImage scale(BufferedImage src, int w, int h) {
		BufferedImage cur = src;
		int cw = src.getWidth(), ch = src.getHeight();
		if (cw == w && ch == h) return src;
		while (cw != w || ch != h) {
			int nw = Math.max(w, cw / 2), nh = Math.max(h, ch / 2);
			if (cw / 2 < w) nw = w;
			if (ch / 2 < h) nh = h;
			BufferedImage next = new BufferedImage(nw, nh, BufferedImage.TYPE_INT_ARGB);
			Graphics2D g = next.createGraphics();
			g.setComposite(AlphaComposite.Src);
			g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
			g.drawImage(cur, 0, 0, nw, nh, null);
			g.dispose();
			cur = next;
			cw = nw;
			ch = nh;
		}
		return cur;
	}

	private static int[] pixels(BufferedImage img) {
		return img.getRGB(0, 0, img.getWidth(), img.getHeight(), null, 0, img.getWidth());
	}

	private static Node child(Node parent, String name) {
		if (parent == null) return null;
		for (Node n = parent.getFirstChild(); n != null; n = n.getNextSibling()) {
			if (n.getNodeName().equals(name)) return n;
		}
		return null;
	}

	private static String attr(Node n, String name, String def) {
		if (!(n instanceof IIOMetadataNode e) || !e.hasAttribute(name)) return def;
		return e.getAttribute(name);
	}

	private static int intAttr(Node n, String name, int def) {
		try {
			return Integer.parseInt(attr(n, name, String.valueOf(def)));
		} catch (NumberFormatException e) {
			return def;
		}
	}
}
