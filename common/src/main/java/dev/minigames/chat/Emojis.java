package dev.minigames.chat;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * The mod's own small emoji set (Minecraft's font can't draw colour emoji). Each one is an 11 x 11
 * pixel sprite defined below as rows of palette letters, original art in the mod's style.
 *
 * <p>Messages travel as plain text: {@code :fire:} shortcodes or Unicode emoji. {@link #parse} turns
 * both into sprites when a message is shown, so older clients still see readable text. Pure Java (no
 * Minecraft classes), so the parser can be tested headless.
 */
public final class Emojis {
	/** Sprite size in pixels (and in GUI units when drawn at 1x). */
	public static final int SIZE = 11;

	/** One emoji: its main shortcode, other shortcodes, Unicode forms and pixel rows. */
	public record Emoji(int index, String name, List<String> aliases, List<String> unicode, String[] art) {
		public String code() {
			return ":" + name + ":";
		}
	}

	/** A piece of a parsed message: plain text or one emoji. */
	public sealed interface Seg permits Text, Icon {
	}

	public record Text(String text) implements Seg {
	}

	public record Icon(int emoji) implements Seg {
	}

	private static final Map<Character, Integer> PALETTE = new HashMap<>();

	static {
		Object[] p = {
				'o', 0xFF6B4413, 'y', 0xFFFFC83D, 'Y', 0xFFFFE58A, 'd', 0xFF3A2414,
				'r', 0xFFF0414F, 'R', 0xFFA3212F, 'p', 0xFFFF8FAB, 'w', 0xFFFFFFFF,
				'b', 0xFF5EC8FF, 'B', 0xFF2F72D8, 'g', 0xFF35C77F, 'G', 0xFF1E8A55,
				'O', 0xFFFF8A1F, 'n', 0xFF9A6234, 'N', 0xFF5E3A1C, 'k', 0xFF17181D,
				'l', 0xFFE4E7EE, 'L', 0xFF8E95A3, 'v', 0xFF9B7BFF, 'V', 0xFF6A4BD8,
				'c', 0xFF6FE7F0, 'C', 0xFF2AA9B8, 'h', 0xFFE8A92E, 'a', 0xFFFF7A45,
				'A', 0xFF8A2A12, 'f', 0xFFFF5A2B,
		};
		for (int i = 0; i < p.length; i += 2) PALETTE.put((Character) p[i], (Integer) p[i + 1]);
	}

	// ----- art -----

	private static final String[] FACE = {
			"...ooooo...",
			"..oyyyyyo..",
			".oyYyyyyyo.",
			"oyYyyyyyyyo",
			"oyyyyyyyyyo",
			"oyyyyyyyyyo",
			"oyyyyyyyyyo",
			"oyyyyyyyyyo",
			".oyyyyyyyo.",
			"..oyyyyyo..",
			"...ooooo...",
	};

	/** The round face with features drawn over it ('.' in the overlay keeps the face). */
	private static String[] face(String... overlay) {
		return face('y', 'Y', 'o', overlay);
	}

	private static String[] face(char fill, char light, char edge, String... overlay) {
		String[] out = new String[SIZE];
		for (int y = 0; y < SIZE; y++) {
			char[] row = FACE[y].replace('y', fill).replace('Y', light).replace('o', edge).toCharArray();
			if (y < overlay.length) {
				String o = overlay[y];
				for (int x = 0; x < SIZE && x < o.length(); x++) {
					if (o.charAt(x) != '.') row[x] = o.charAt(x);
				}
			}
			out[y] = new String(row);
		}
		return out;
	}

	private static String[] flipVertical(String[] art) {
		String[] out = new String[art.length];
		for (int i = 0; i < art.length; i++) out[i] = art[art.length - 1 - i];
		return out;
	}

	private static final String E = "...........";

	private static final String[] THUMBS_UP = {
			"....oo.....",
			"...oyyo....",
			"...oyyo....",
			"..oyyyo....",
			"BBoyyyyoooo",
			"BBoyyyyyyyo",
			"BBoyyyyoooo",
			"BBoyyyyyyyo",
			"BBoyyyyoooo",
			"BBoyyyyyyo.",
			"..oooooooo.",
	};

	private static final String[] HEART = {
			E,
			"..rr...rr..",
			".rrrr.rrrr.",
			"rwwrrrrrrrr",
			"rwrrrrrrrrr",
			"rrrrrrrrrrr",
			".rrrrrrrrr.",
			"..rrrrrrR..",
			"...rrrrR...",
			"....rrR....",
			".....R.....",
	};

	private static final List<Emoji> ALL = new ArrayList<>();
	private static final Map<String, Integer> BY_CODE = new HashMap<>();
	private static final Map<String, Integer> BY_UNICODE = new LinkedHashMap<>();
	private static int longestUnicode;

	private static void add(String name, String aliases, String unicode, String[] art) {
		if (art.length != SIZE) throw new IllegalStateException(name + ": " + art.length + " rows");
		for (String row : art) {
			if (row.length() != SIZE) throw new IllegalStateException(name + ": row '" + row + "'");
		}
		List<String> al = aliases.isEmpty() ? List.of() : List.of(aliases.split(" "));
		List<String> uni = new ArrayList<>();
		for (String hex : unicode.isEmpty() ? new String[0] : unicode.split(" ")) {
			uni.add(new String(Character.toChars(Integer.parseInt(hex, 16))));
		}
		int index = ALL.size();
		ALL.add(new Emoji(index, name, al, List.copyOf(uni), art));
		BY_CODE.put(name, index);
		for (String a : al) BY_CODE.put(a, index);
		for (String u : uni) {
			BY_UNICODE.put(u, index);
			longestUnicode = Math.max(longestUnicode, u.length());
		}
	}

	static {
		add("smile", "slight_smile blush happy", "1F642 1F60A 263A", face(
				E, E, E,
				"...d...d...",
				"...d...d...",
				E,
				"..d.....d..",
				"...ddddd..."));
		add("grin", "grinning smiley", "1F600 1F603 1F604 1F601", face(
				E, E, E,
				"...d...d...",
				"...d...d...",
				E,
				"..ddddddd..",
				"..dwwwwwd..",
				"...ddddd..."));
		add("joy", "laugh lol laughing rofl", "1F602 1F923 1F606", face(
				E, E, E,
				"...d...d...",
				"..d.d.d.d..",
				"b.........b",
				"bbdddddddbb",
				".bdwwwwwdb.",
				"...dpppd..."));
		add("wink", "", "1F609", face(
				E, E, E,
				"...d.......",
				"...d..ddd..",
				E,
				"..d.....d..",
				"...ddddd..."));
		add("heart_eyes", "love_eyes", "1F60D 1F970", face(
				E, E, E,
				"..r.r.r.r..",
				"..rrr.rrr..",
				"...r...r...",
				"..d.....d..",
				"...ddddd..."));
		add("tongue", "stuck_out_tongue p", "1F61B 1F61C 1F61D", face(
				E, E, E,
				"...d...d...",
				"...d...d...",
				E,
				"..ddddddd..",
				".....pp....",
				".....pp...."));
		add("cool", "sunglasses", "1F60E", face(
				E, E, E,
				"kkkkkkkkkkk",
				".kwkk.kwkk.",
				"..kk...kk..",
				".......d...",
				"...ddddd..."));
		add("thinking", "think hmm", "1F914", face(
				E, E,
				"..ddd......",
				"...d...d...",
				"...d...d...",
				E,
				"....dddd...",
				"....h......",
				"...hhh.....",
				"..hhhh.....",
				"..hhh......"));
		add("sweat", "sweat_smile", "1F605", face(
				E,
				".........b.",
				".........bb",
				"...d...d.bb",
				"..d.d.d.d..",
				E,
				"..ddddddd..",
				"...dwwwd..."));
		add("cry", "sad", "1F622 1F972 1F625 1F641 2639", face(
				E, E, E,
				"...d...d...",
				"...d...d...",
				"..b........",
				"..b.ddd....",
				"..bd...d...",
				"..b........"));
		add("sob", "crying", "1F62D", face(
				E, E, E,
				"..ddd.ddd..",
				"..b.....b..",
				"..b.ddd.b..",
				"..bd...db..",
				"..bdpppdb..",
				"..b.ddd.b..",
				"..b.....b.."));
		add("angry", "rage mad", "1F620 1F621 1F92C", face('a', 'a', 'A',
				E, E,
				"..d.....d..",
				"...dd.dd...",
				"...d...d...",
				E,
				"...ddddd...",
				"..d.....d.."));
		add("shock", "open_mouth wow omg scream", "1F62E 1F632 1F631 1F62F", face(
				E, E, E,
				"...d...d...",
				"...d...d...",
				E,
				"....ddd....",
				"...dkkkd...",
				"....ddd...."));
		add("neutral", "meh", "1F610 1F611", face(
				E, E, E,
				"...d...d...",
				"...d...d...",
				E, E,
				"...ddddd..."));
		add("unamused", "eyeroll rolling_eyes", "1F612 1F644", face(
				E, E, E,
				"..ddd.ddd..",
				"....d...d..",
				E, E,
				"....dddd..."));
		add("sleepy", "sleeping zzz", "1F634 1F4A4", face(
				"........vvv",
				".........v.",
				"........vvv",
				E,
				"..dd...dd..",
				E, E,
				"....dd....."));
		add("skull", "dead", "1F480 2620", new String[] {
				"...lllll...",
				".lllllllll.",
				"lllllllllll",
				"llkkklkkkll",
				"llkkklkkkll",
				"lllllklllll",
				".lllllllll.",
				"..lLlLlLl..",
				"..lLlLlLl..",
				"...lllll...",
				E});
		add("poop", "", "1F4A9", new String[] {
				".....n.....",
				"....nnn....",
				"...nnnnn...",
				"..NNNNNNN..",
				"..nnnnnnn..",
				".nnwknwknn.",
				".nnwknwknn.",
				".nnnkkknnn.",
				"NNNNNNNNNNN",
				"nnnnnnnnnnn",
				".nnnnnnnnn."});
		add("heart", "love <3", "2764 2665 1F496 1F495 1F497 1F493", HEART);
		add("broken_heart", "heartbreak", "1F494", new String[] {
				E,
				"..rr...rr..",
				".rrrr.rrrr.",
				"rwwrr.rrrrr",
				"rwrrrr.rrrr",
				"rrrrr.rrrrr",
				".rrrrr.rrr.",
				"..rrr.rrR..",
				"...rrr.R...",
				"....r.R....",
				E});
		add("thumbsup", "+1 thumbs_up like yes", "1F44D", THUMBS_UP);
		add("thumbsdown", "-1 thumbs_down dislike no", "1F44E", flipVertical(THUMBS_UP));
		add("clap", "clapping", "1F44F", new String[] {
				"..Y.....Y..",
				"Y.........Y",
				"...oo.oo...",
				"..oyyoyyo..",
				"..oyyoyyo..",
				".oyyyoyyyo.",
				".oyyyoyyyo.",
				".oyyyoyyyo.",
				"..oyyoyyo..",
				"...oyoyo...",
				"....o.o...."});
		add("wave", "hi hello bye", "1F44B", new String[] {
				"..o.o.o....",
				".oyoyoyo...",
				".oyoyoyo.o.",
				".oyoyoyooyo",
				".oyyyyyoyyo",
				".oyyyyyyyo.",
				".oyyyyyyyo.",
				"..oyyyyyo..",
				"..oyyyyyo..",
				"...ooooo...",
				E});
		add("fire", "lit flame", "1F525", new String[] {
				".....f.....",
				"....ff.....",
				"....fff..f.",
				"...ffOf.ff.",
				"..ffOOffff.",
				".ffOOOOfff.",
				".ffOOyOOff.",
				"ffOOyyyOOff",
				"ffOyyyyyOff",
				".fOyyyyyOf.",
				"..fffffff.."});
		add("star", "", "2B50 1F31F 2605", new String[] {
				".....o.....",
				"....oyo....",
				"....oYo....",
				"ooooyYyoooo",
				"oyyyyyyyyyo",
				".oyyyyyyyo.",
				"..oyyyyyo..",
				"..oyyyyyo..",
				".oyyoooyyo.",
				".oyo...oyo.",
				".oo.....oo."});
		add("sparkles", "sparkle shiny", "2728", new String[] {
				"..y........",
				".yYy...y...",
				"..y....y...",
				"......yYy..",
				"....yyYwYyy",
				"......yYy..",
				"..y....y...",
				".yYy...y...",
				"..y........",
				E, E});
		add("party", "tada celebrate confetti", "1F389 1F973 1F38A", new String[] {
				".r....y..b.",
				"....v......",
				"..g...OOO.r",
				"....OOyyO..",
				"...OyyOyO..",
				"..OyOyyO..y",
				"..OyyOyO.v.",
				".OyOyyO....",
				".OyyOO..g..",
				"OyOO.......",
				"OO.....r..."});
		add("eyes", "look", "1F440", new String[] {
				E, E,
				".LLL...LLL.",
				"LwwwL.LwwwL",
				"LwwwL.LwwwL",
				"LwkkL.LwkkL",
				"LwkkL.LwkkL",
				"LwwwL.LwwwL",
				".LLL...LLL.",
				E, E});
		add("100", "hundred", "1F4AF", new String[] {
				E,
				".r..rrr.rrr",
				"rr..r.r.r.r",
				".r..r.r.r.r",
				".r..r.r.r.r",
				".r..r.r.r.r",
				"rrr.rrr.rrr",
				E,
				"rrrrrrrrrrr",
				E,
				".rrrrrrrrrr"});
		add("check", "yes_check done white_check_mark", "2705 2714 2611", new String[] {
				".ggggggggg.",
				"ggggggggggg",
				"ggggggggwwg",
				"gggggggwwwg",
				"ggggggwwwgg",
				"gwwggwwwggg",
				"gwwwwwwgggg",
				"ggwwwwggggg",
				"gggwwgggggg",
				"ggggggggggg",
				".ggggggggg."});
		add("cross", "x no_entry wrong", "274C 2716 274E", new String[] {
				E,
				".rr.....rr.",
				".rrr...rrr.",
				"..rrr.rrr..",
				"...rrrrr...",
				"....rrr....",
				"...rrrrr...",
				"..rrr.rrr..",
				".rrr...rrr.",
				".rr.....rr.",
				E});
		add("gg", "goodgame good_game", "", new String[] {
				E,
				".vvvvvvvvv.",
				"vvvvvvvvvvv",
				"vvwwwvwwwvv",
				"vvwvvvwvvvv",
				"vvwvwvwvwvv",
				"vvwvwvwvwvv",
				"vvwwwvwwwvv",
				"vvvvvvvvvvv",
				".VVVVVVVVV.",
				E});
		add("trophy", "win cup", "1F3C6", new String[] {
				"..yyyyyyy..",
				"OOyYyyyyyOO",
				"O.yYyyyyy.O",
				"O.yYyyyyy.O",
				".OyyyyyyyO.",
				"...yyyyy...",
				"....yyy....",
				".....y.....",
				"....OOO....",
				"...yyyyy...",
				"...OOOOO..."});
		add("crown", "king queen", "1F451", new String[] {
				E,
				"y....y....y",
				"yy..yyy..yy",
				"yyy.yyy.yyy",
				"yyyyyyyyyyy",
				"yyryyByyryy",
				"yyyyyyyyyyy",
				"OOOOOOOOOOO",
				E, E, E});
		add("diamond", "gem", "1F48E", new String[] {
				E,
				"...ccccc...",
				"..cwcccCc..",
				".cwccccCCc.",
				"ccccccccCCc",
				".CcccccCCc.",
				"..CccccCc..",
				"...CcccC...",
				"....CcC....",
				".....C.....",
				E});
		add("question", "what huh", "2753 2754", new String[] {
				"...rrrrr...",
				"..rr...rr..",
				"..rr...rr..",
				".......rr..",
				"......rr...",
				".....rr....",
				".....rr....",
				E,
				".....rr....",
				".....rr....",
				E});
	}

	private Emojis() {
	}

	public static List<Emoji> all() {
		return Collections.unmodifiableList(ALL);
	}

	public static int count() {
		return ALL.size();
	}

	public static Emoji get(int index) {
		return ALL.get(index);
	}

	/** The emoji with this shortcode or alias (without colons, any case), or -1. */
	public static int byCode(String code) {
		Integer i = BY_CODE.get(code.toLowerCase(Locale.ROOT));
		return i == null ? -1 : i;
	}

	/** ARGB pixels, row by row, SIZE x SIZE. */
	public static int[] pixels(int index) {
		String[] art = ALL.get(index).art();
		int[] out = new int[SIZE * SIZE];
		for (int y = 0; y < SIZE; y++) {
			for (int x = 0; x < SIZE; x++) {
				Integer c = PALETTE.get(art[y].charAt(x));
				out[y * SIZE + x] = c == null ? 0 : c;
			}
		}
		return out;
	}

	// ----- parsing -----

	private static boolean codeChar(char c) {
		return (c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z') || (c >= '0' && c <= '9') || c == '_' || c == '+' || c == '-' || c == '<';
	}

	/** Length of a Unicode emoji known to the set starting at i (0 if none). */
	private static int unicodeAt(String s, int i, int[] found) {
		int max = Math.min(longestUnicode, s.length() - i);
		for (int len = max; len >= 1; len--) {
			Integer e = BY_UNICODE.get(s.substring(i, i + len));
			if (e != null) {
				found[0] = e;
				return len;
			}
		}
		return 0;
	}

	/** Variation selectors, skin tones and joiners that may follow an emoji and are dropped with it. */
	private static int skipModifiers(String s, int i) {
		while (i < s.length()) {
			int cp = s.codePointAt(i);
			if (cp == 0xFE0F || cp == 0xFE0E || cp == 0x200D || (cp >= 0x1F3FB && cp <= 0x1F3FF)) i += Character.charCount(cp);
			else break;
		}
		return i;
	}

	/** Splits a message into text and emoji: {@code :shortcode:} and known Unicode emoji become icons. */
	public static List<Seg> parse(String s) {
		List<Seg> out = new ArrayList<>();
		StringBuilder text = new StringBuilder();
		int[] found = new int[1];
		int i = 0;
		while (i < s.length()) {
			char c = s.charAt(i);
			if (c == ':') {
				int end = i + 1;
				while (end < s.length() && end - i <= 25 && codeChar(s.charAt(end))) end++;
				if (end < s.length() && s.charAt(end) == ':' && end > i + 1) {
					int e = byCode(s.substring(i + 1, end));
					if (e >= 0) {
						flush(out, text);
						out.add(new Icon(e));
						i = end + 1;
						continue;
					}
				}
			}
			int len = unicodeAt(s, i, found);
			if (len > 0) {
				flush(out, text);
				out.add(new Icon(found[0]));
				i = skipModifiers(s, i + len);
				continue;
			}
			text.append(c);
			i++;
		}
		flush(out, text);
		return out;
	}

	private static void flush(List<Seg> out, StringBuilder text) {
		if (text.isEmpty()) return;
		out.add(new Text(text.toString()));
		text.setLength(0);
	}

	/** Replaces known Unicode emoji with their shortcodes, for the input box (its font can't draw them). */
	public static String toShortcodes(String s) {
		StringBuilder sb = null;
		int[] found = new int[1];
		int i = 0, copied = 0;
		while (i < s.length()) {
			int len = unicodeAt(s, i, found);
			if (len > 0) {
				if (sb == null) sb = new StringBuilder();
				sb.append(s, copied, i).append(':').append(ALL.get(found[0]).name()).append(':');
				i = skipModifiers(s, i + len);
				copied = i;
			} else {
				i++;
			}
		}
		if (sb == null) return s;
		return sb.append(s, copied, s.length()).toString();
	}
}
