package dev.minigames.chat;

import java.awt.image.BufferedImage;
import java.awt.image.IndexColorModel;
import java.io.ByteArrayOutputStream;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import javax.imageio.IIOImage;
import javax.imageio.ImageIO;
import javax.imageio.ImageTypeSpecifier;
import javax.imageio.ImageWriteParam;
import javax.imageio.ImageWriter;
import javax.imageio.metadata.IIOMetadata;
import javax.imageio.metadata.IIOMetadataNode;
import javax.imageio.stream.ImageOutputStream;

import dev.minigames.chat.Emojis.Icon;
import dev.minigames.chat.Emojis.Seg;
import dev.minigames.chat.Emojis.Text;

/**
 * Headless checks of the chat's emoji shortcode parser and the GIF frame compositor (no Minecraft
 * needed). The GIF is generated here with ImageIO: frame offsets, transparency and every disposal
 * method. Run with {@code gradlew chatTest}.
 */
public final class ChatParsingTest {
	private static int fails;

	private static void check(boolean ok, String what) {
		System.out.println((ok ? "PASS  " : "FAIL  ") + what);
		if (!ok) fails++;
	}

	public static void main(String[] args) throws Exception {
		emojis();
		gif();
		System.out.println(fails == 0 ? "All chat checks passed" : fails + " chat check(s) FAILED");
		if (fails > 0) System.exit(1);
	}

	// ----- emoji -----

	private static int icon(Seg s) {
		return s instanceof Icon i ? i.emoji() : -1;
	}

	private static String text(Seg s) {
		return s instanceof Text t ? t.text() : null;
	}

	private static void emojis() {
		int fire = Emojis.byCode("fire");
		check(fire >= 0 && Emojis.byCode("FIRE") == fire, "shortcodes are found in any case");
		check(Emojis.count() >= 30 && Emojis.count() <= 40, "30 to 40 emoji (" + Emojis.count() + ")");

		Set<String> codes = new HashSet<>();
		boolean unique = true, sized = true;
		for (Emojis.Emoji e : Emojis.all()) {
			unique &= codes.add(e.name());
			for (String a : e.aliases()) unique &= codes.add(a);
			int[] px = Emojis.pixels(e.index());
			int opaque = 0;
			for (int p : px) if ((p >>> 24) != 0) opaque++;
			sized &= px.length == Emojis.SIZE * Emojis.SIZE && opaque > 10;
		}
		check(unique, "no shortcode or alias is used twice");
		check(sized, "every sprite is 11x11 and not blank");

		List<Seg> p = Emojis.parse("this is :fire: lit");
		check(p.size() == 3 && "this is ".equals(text(p.get(0))) && icon(p.get(1)) == fire && " lit".equals(text(p.get(2))),
				"text :fire: text splits into text, icon, text");

		p = Emojis.parse(":fire::fire:");
		check(p.size() == 2 && icon(p.get(0)) == fire && icon(p.get(1)) == fire, "two shortcodes back to back");

		p = Emojis.parse("time is 12:30:45 ok :nope: :");
		check(p.size() == 1 && "time is 12:30:45 ok :nope: :".equals(text(p.get(0))), "clock times and unknown codes stay text");

		p = Emojis.parse("gg :+1: :-1: :<3:");
		check(icon(p.get(1)) == Emojis.byCode("thumbsup") && icon(p.get(3)) == Emojis.byCode("thumbsdown") && icon(p.get(5)) == Emojis.byCode("heart"),
				"aliases :+1: :-1: :<3:");

		p = Emojis.parse("hot 🔥!");
		check(p.size() == 3 && icon(p.get(1)) == fire && "!".equals(text(p.get(2))), "Unicode 🔥 becomes the fire sprite");

		p = Emojis.parse("❤️👍🏽");
		check(p.size() == 2 && icon(p.get(0)) == Emojis.byCode("heart") && icon(p.get(1)) == Emojis.byCode("thumbsup"),
				"variation selector and skin tone are dropped with the emoji");

		p = Emojis.parse("🦄 unicorn");
		check(p.size() == 1 && text(p.get(0)).startsWith("🦄"), "Unicode emoji outside the set stay text");

		check(Emojis.toShortcodes("so 😂😂 lol").equals("so :joy::joy: lol"), "pasted Unicode turns into shortcodes for the input box");
		check(Emojis.toShortcodes("plain").equals("plain"), "text without emoji is unchanged");
		check(Emojis.parse("").isEmpty(), "empty message has no segments");
	}

	// ----- GIF -----

	private static final int RED = 0xFFFF0000, BLUE = 0xFF0000FF, GREEN = 0xFF00FF00, WHITE = 0xFFFFFFFF, CLEAR = 0;

	/** 4-colour palette plus a transparent entry (index 4). */
	private static final IndexColorModel PALETTE = new IndexColorModel(8, 5,
			new byte[] {(byte) 255, 0, 0, (byte) 255, 0},
			new byte[] {0, 0, (byte) 255, (byte) 255, 0},
			new byte[] {0, (byte) 255, 0, (byte) 255, 0}, 4);

	private static BufferedImage frame(int w, int h, int index) {
		BufferedImage img = new BufferedImage(w, h, BufferedImage.TYPE_BYTE_INDEXED, PALETTE);
		for (int y = 0; y < h; y++) for (int x = 0; x < w; x++) img.getRaster().setSample(x, y, 0, index);
		return img;
	}

	private static void addFrame(ImageWriter writer, BufferedImage img, int x, int y, String disposal, int delayCs) throws Exception {
		ImageWriteParam param = writer.getDefaultWriteParam();
		IIOMetadata meta = writer.getDefaultImageMetadata(ImageTypeSpecifier.createFromRenderedImage(img), param);
		String fmt = "javax_imageio_gif_image_1.0";
		IIOMetadataNode root = new IIOMetadataNode(fmt);
		IIOMetadataNode desc = new IIOMetadataNode("ImageDescriptor");
		desc.setAttribute("imageLeftPosition", String.valueOf(x));
		desc.setAttribute("imageTopPosition", String.valueOf(y));
		desc.setAttribute("imageWidth", String.valueOf(img.getWidth()));
		desc.setAttribute("imageHeight", String.valueOf(img.getHeight()));
		desc.setAttribute("interlaceFlag", "FALSE");
		root.appendChild(desc);
		IIOMetadataNode gce = new IIOMetadataNode("GraphicControlExtension");
		gce.setAttribute("disposalMethod", disposal);
		gce.setAttribute("userInputFlag", "FALSE");
		gce.setAttribute("transparentColorFlag", "TRUE");
		gce.setAttribute("delayTime", String.valueOf(delayCs));
		gce.setAttribute("transparentColorIndex", "4");
		root.appendChild(gce);
		meta.mergeTree(fmt, root);
		writer.writeToSequence(new IIOImage(img, null, meta), param);
	}

	private static byte[] makeGif() throws Exception {
		ImageWriter writer = ImageIO.getImageWritersByFormatName("gif").next();
		ByteArrayOutputStream bytes = new ByteArrayOutputStream();
		try (ImageOutputStream out = ImageIO.createImageOutputStream(bytes)) {
			writer.setOutput(out);
			IIOMetadata stream = writer.getDefaultStreamMetadata(writer.getDefaultWriteParam());
			String sf = "javax_imageio_gif_stream_1.0";
			IIOMetadataNode sroot = new IIOMetadataNode(sf);
			IIOMetadataNode lsd = new IIOMetadataNode("LogicalScreenDescriptor");
			lsd.setAttribute("logicalScreenWidth", "8");
			lsd.setAttribute("logicalScreenHeight", "8");
			lsd.setAttribute("colorResolution", "8");
			lsd.setAttribute("pixelAspectRatio", "0");
			sroot.appendChild(lsd);
			stream.mergeTree(sf, sroot);
			writer.prepareWriteSequence(stream);
			addFrame(writer, frame(8, 8, 0), 0, 0, "none", 10);                     // red everywhere
			addFrame(writer, frame(4, 4, 1), 2, 2, "restoreToBackgroundColor", 5);  // blue square, then cleared
			addFrame(writer, frame(2, 2, 2), 0, 0, "restoreToPrevious", 0);         // green corner, then undone
			BufferedImage last = frame(2, 2, 4);                                     // transparent but one pixel
			last.getRaster().setSample(1, 1, 0, 3);
			addFrame(writer, last, 6, 6, "none", 7);                                 // white at (7,7) only
			writer.endWriteSequence();
		}
		writer.dispose();
		return bytes.toByteArray();
	}

	private static int px(int[] f, int x, int y) {
		return f[y * 8 + x];
	}

	private static void gif() throws Exception {
		byte[] data = makeGif();
		GifDecoder.Result r = GifDecoder.decode(data, 120, 200);
		check(r.width() == 8 && r.height() == 8, "canvas is the logical screen, 8x8 (" + r.width() + "x" + r.height() + ")");
		check(r.frames().size() == 4, "4 frames decoded (" + r.frames().size() + ")");
		if (r.frames().size() != 4) return;
		check(r.delays()[0] == 100 && r.delays()[1] == 50 && r.delays()[2] == 100 && r.delays()[3] == 70,
				"delays in ms, 0 played as 100 (" + r.delays()[0] + "," + r.delays()[1] + "," + r.delays()[2] + "," + r.delays()[3] + ")");

		int[] f0 = r.frames().get(0), f1 = r.frames().get(1), f2 = r.frames().get(2), f3 = r.frames().get(3);
		check(px(f0, 0, 0) == RED && px(f0, 7, 7) == RED, "frame 1 is all red");
		check(px(f1, 2, 2) == BLUE && px(f1, 5, 5) == BLUE && px(f1, 1, 1) == RED && px(f1, 6, 6) == RED,
				"frame 2 draws the blue square at its offset (2,2) over frame 1");
		check(px(f2, 3, 3) == CLEAR && px(f2, 5, 2) == CLEAR, "restore to background cleared the blue square before frame 3");
		check(px(f2, 0, 0) == GREEN && px(f2, 1, 1) == GREEN && px(f2, 2, 0) == RED, "frame 3 draws green at (0,0)");
		check(px(f3, 0, 0) == RED && px(f3, 1, 1) == RED, "restore to previous brought back red under the green corner");
		check(px(f3, 7, 7) == WHITE, "frame 4 draws its opaque pixel at (7,7)");
		check(px(f3, 6, 6) == RED && px(f3, 7, 6) == RED, "frame 4's transparent pixels leave red showing");
		check(px(f3, 3, 3) == CLEAR, "the cleared square stays clear in later frames");

		GifDecoder.Result small = GifDecoder.decode(data, 2, 4);
		check(small.width() == 4 && small.height() == 4 && small.frames().size() == 2 && small.frames().get(0).length == 16,
				"frame cap (2) and size cap (4 px) are applied");

		boolean failed = false;
		try {
			GifDecoder.decode(new byte[] {'G', 'I', 'F', '8', '9', 'a', 1, 2}, 120, 200);
		} catch (Exception e) {
			failed = true;
		}
		check(failed, "a broken GIF throws instead of returning nothing");
	}
}
