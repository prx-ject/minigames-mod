package dev.minigames.ui;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import dev.minigames.MinigamesClient;
import dev.minigames.MinigamesState;
import dev.minigames.chat.ChatState;
import dev.minigames.chat.Emojis;
import dev.minigames.chat.GifCache;
import dev.minigames.net.RelayConnection;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import dev.minigames.mc.Gfx;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.network.chat.Component;

/**
 * The menu's Chat tab: the relay's shared room and direct messages, with the mod's own emoji and
 * KLIPY GIFs. Message list (wheel to scroll, sticks to the bottom), players-online column, input box,
 * and the emoji and GIF pickers, which are drawn last from {@link #drawPopups}.
 */
final class ChatPanel {
	private static final int PAD = 6, HEADER_H = 11, LINE_H = 12, GROUP_GAP = 6, MSG_GAP = 2;
	private static final int GIF_MAX_W = 160, GIF_MAX_H = 120;
	private static final int INPUT_H = 20;
	private static final int EMOJI_COLS = 8, EMOJI_CELL = 16;
	private static final int ITEM_H = 24;
	private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("HH:mm");
	private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("d MMM HH:mm", Locale.ENGLISH);

	/** What's typed, kept while the game runs so an unsent message survives closing the menu. */
	private static String draft = "";

	private final MenuScreen screen;
	private EditBox input, gifSearch;

	// layout from init()
	private int x, y, w, h;
	private int listX, listY, listW, listH;
	private int inputX, inputY, inputW;
	private int emojiBtnX, gifBtnX, itemBtnX;
	private int colX, colW;
	private int gifX, gifY, gifW, gifH;
	private int emX, emY, emW, emH;

	// message list
	private final List<Block> blocks = new ArrayList<>();
	private int laidVersion = -1, laidWidth = -1;
	private int contentH;
	/** Distance scrolled up from the bottom; 0 sticks to the newest message. */
	private float scroll, scrollTarget;
	private boolean newPill;
	private long offlineFlashAt = -10_000, longFlashAt = -10_000;

	// pickers
	private boolean emojiOpen, gifOpen;
	private float gifScroll, gifScrollTarget;
	private long searchAt = -1;
	private ChatState.Gif bigGif;

	ChatPanel(MenuScreen screen) {
		this.screen = screen;
	}

	private static Font font() {
		return Minecraft.getInstance().font;
	}

	private static ChatState chat() {
		return MinigamesClient.state().chat();
	}

	private static boolean online() {
		return MinigamesClient.connection().status() == RelayConnection.Status.ONLINE;
	}

	// ----- setup -----

	/** Lays the tab out in the body rectangle and makes its two text boxes (the screen adds them). */
	List<EditBox> init(int bx, int by, int bw, int bh) {
		x = bx;
		y = by;
		w = bw;
		h = bh;
		colW = w >= 360 ? 92 : 0;
		listX = x;
		listY = y;
		listW = w - (colW > 0 ? colW + 8 : 0);
		listH = h - INPUT_H - 6;
		inputY = y + h - INPUT_H;
		gifBtnX = listX + listW - 30;
		emojiBtnX = gifBtnX - 4 - 20;
		itemBtnX = emojiBtnX - 4 - 20;
		inputX = listX;
		inputW = itemBtnX - 4 - inputX;
		colX = listX + listW + 8;

		gifW = Math.min(listW, 268);
		gifH = Math.min(listH, 206);
		gifX = listX + listW - gifW;
		gifY = inputY - 4 - gifH;

		emW = EMOJI_COLS * EMOJI_CELL + 10;
		int rows = (Emojis.count() + EMOJI_COLS - 1) / EMOJI_COLS;
		emH = rows * EMOJI_CELL + 10 + 13;
		emX = Math.max(listX, emojiBtnX + 20 - emW);
		emY = inputY - 4 - emH;

		Font font = font();
		input = new EditBox(font, inputX + 8, inputY + 6, inputW - 16, 12, Component.literal("Chat message"));
		input.setMaxLength(ChatState.MAX_LEN + 600); // room for a picture link, which is sent apart from the text
		input.setBordered(false);
		input.setTextColor(Theme.TEXT);
		input.setValue(draft);
		input.setResponder(v -> {
			String conv = Emojis.toShortcodes(v);
			if (!conv.equals(v)) {
				input.setValue(conv); // pasted Unicode emoji become :shortcodes: (the box can't draw them)
				return;
			}
			draft = v;
		});

		gifSearch = new EditBox(font, gifX + 14, gifY + 11, gifW - 28, 12, Component.literal("Search GIFs"));
		gifSearch.setMaxLength(60);
		gifSearch.setBordered(false);
		gifSearch.setTextColor(Theme.TEXT);
		dev.minigames.mc.Mc.setHint(gifSearch, "Search KLIPY");
		gifSearch.setResponder(v -> searchAt = MinigamesClient.now() + 400);
		laidWidth = -1;
		return List.of(input, gifSearch);
	}

	/** Shows or hides the text boxes when the tab opens or closes. */
	void setVisible(boolean on) {
		if (input == null) return;
		input.visible = input.active = on;
		gifSearch.visible = gifSearch.active = on && gifOpen;
		if (!on) {
			input.setFocused(false);
			gifSearch.setFocused(false);
			emojiOpen = gifOpen = false;
			bigGif = null;
		}
	}

	void focusInput() {
		if (input == null) return;
		gifSearch.setFocused(false);
		input.setFocused(true);
		screen.setFocused(input);
	}

	boolean inputFocused() {
		return input != null && input.isFocused();
	}

	boolean searchFocused() {
		return gifSearch != null && gifSearch.isFocused() && gifOpen;
	}

	/** Enter in the GIF search box: search now instead of after the typing pause. */
	void searchNow() {
		searchAt = MinigamesClient.now();
	}

	/** Esc closes the big GIF, then a picker. True if something closed. */
	boolean closePopup() {
		if (bigGif != null) {
			bigGif = null;
			return true;
		}
		if (gifOpen || emojiOpen) {
			setGifOpen(false);
			emojiOpen = false;
			focusInput();
			return true;
		}
		return false;
	}

	private void setGifOpen(boolean on) {
		gifOpen = on;
		gifSearch.visible = gifSearch.active = on;
		if (on) {
			emojiOpen = false;
			gifSearch.setFocused(true);
			input.setFocused(false);
			screen.setFocused(gifSearch);
			ChatState c = chat();
			if (!c.gifSearching() && (c.gifResults().isEmpty() || !c.gifQuery().equalsIgnoreCase(gifSearch.getValue().trim()))) {
				gifScrollTarget = gifScroll = 0;
				c.searchGifs(gifSearch.getValue(), false);
			}
		} else {
			gifSearch.setFocused(false);
		}
	}

	/** Fills the box with "/msg Name " to start a direct message. */
	void dmPrefill(String name) {
		if (name.equalsIgnoreCase(MinigamesState.myName())) return;
		input.setValue("/msg " + name + " ");
		focusInput();
		dev.minigames.mc.Mc.cursorToEnd(input);
	}

	// ----- sending -----

	void submit() {
		String raw = input.getValue();
		// admin sign-in typed here stays on this computer (never sent to chat); see Admin.command
		String lower = raw.trim().toLowerCase(java.util.Locale.ROOT);
		if (lower.equals("/mgadmin") || lower.startsWith("/mgadmin ")) {
			input.setValue("");
			MinigamesClient.state().admin().command(raw.trim().substring(8).trim());
			return;
		}
		ChatState.Sent r = chat().send(raw);
		switch (r) {
			case SENT -> {
				String[] dm = ChatState.dmCommand(raw);
				input.setValue(dm != null ? "/msg " + dm[0] + " " : "");
				scrollTarget = 0;
			}
			case OFFLINE -> offlineFlashAt = MinigamesClient.now();
			case TOO_LONG -> longFlashAt = MinigamesClient.now();
			case NEEDS_NAME -> chat().system("Who to? Type /msg Name your message");
			case COMMAND -> {
				String[] dm = ChatState.dmCommand(raw);
				input.setValue(dm != null ? "/msg " + dm[0] + " " : "");
				scrollTarget = 0;
			}
			default -> {
			}
		}
	}

	/** Shows the held item, with what's typed in the box (if anything) as its message. */
	private void shareHeld() {
		String raw = input.getValue();
		String[] dm = ChatState.dmCommand(raw);
		String body = ChatState.body(raw);
		String text = body.startsWith("/") ? null : body;
		String err = dev.minigames.chat.ItemShare.shareHeld(dmTarget(), text);
		if (err != null) {
			chat().system(err);
		} else {
			input.setValue(dm != null ? "/msg " + dm[0] + " " : "");
			scrollTarget = 0;
		}
		focusInput();
	}

	/** The DM target typed in the box ("/msg Name ..."), or null for the shared room. */
	private String dmTarget() {
		String[] dm = ChatState.dmCommand(input.getValue());
		return dm == null || dm[0].isEmpty() ? null : dm[0];
	}

	// ----- scrolling -----

	void scrolled(double mx, double my, double amount) {
		if (bigGif != null) return;
		if (gifOpen && inside(mx, my, gifX, gifY, gifW, gifH)) {
			gifScrollTarget -= (float) amount * 24;
			return;
		}
		if (emojiOpen && inside(mx, my, emX, emY, emW, emH)) return;
		scrollTarget += (float) amount * 24;
	}

	private static boolean inside(double mx, double my, int x, int y, int w, int h) {
		return mx >= x && my >= y && mx < x + w && my < y + h;
	}

	// ----- layout of messages -----

	/** One message laid out: header (optional), wrapped text runs, emoji and an optional GIF. */
	private static final class Block {
		ChatState.Msg m;
		boolean header, mine, mention;
		int y, h;
		int textTop, lines, gifTop, gifW, gifH, itemTop, itemW;
		final List<Run> runs = new ArrayList<>();
		final List<int[]> icons = new ArrayList<>(); // emoji, x, line
	}

	private record Run(int line, int x, String text, int color) {
	}

	private void layout() {
		ChatState c = chat();
		if (laidVersion == c.version() && laidWidth == listW) return;
		int oldH = contentH;
		int oldCount = blocks.size();
		String oldLast = blocks.isEmpty() ? "" : blocks.get(blocks.size() - 1).m.id();
		blocks.clear();
		int textW = listW - PAD * 2 - 8;
		String me = MinigamesState.myName();
		int yy = 0;
		ChatState.Msg prev = null;
		for (ChatState.Msg m : c.messages()) {
			Block b = new Block();
			b.m = m;
			b.mine = !m.system() && !m.win() && m.from().equalsIgnoreCase(me);
			b.mention = !b.mine && !m.win() && ChatState.mentionsMe(m.text());
			b.header = !m.system() && !m.win() && (prev == null || prev.system() || prev.win() || !prev.from().equalsIgnoreCase(m.from())
					|| !prev.to().equalsIgnoreCase(m.to()) || m.at() - prev.at() > 5 * 60_000);
			yy += prev == null ? 0 : b.header || m.system() || m.win() || prev.win() ? GROUP_GAP : MSG_GAP;
			b.y = yy;
			int hh = 2;
			if (b.header) hh += HEADER_H;
			b.textTop = hh;
			if (!m.text().isEmpty()) {
				b.lines = m.win() ? wrap(b, "\u2605 " + m.text(), textW, Theme.AMBER)
						: wrap(b, m.text(), textW, m.system() ? Theme.errorText() : Theme.TEXT);
				hh += b.lines * LINE_H;
			}
			if (m.gif() != null) {
				ChatState.Media f = m.gif().full();
				int gw = f.w() > 0 ? f.w() : 160, gh = f.h() > 0 ? f.h() : 120;
				float s = Math.min(1f, Math.min(Math.min(GIF_MAX_W, textW) / (float) gw, GIF_MAX_H / (float) gh));
				b.gifW = Math.max(16, Math.round(gw * s));
				b.gifH = Math.max(12, Math.round(gh * s));
				b.gifTop = hh + 1;
				hh += b.gifH + 3;
			}
			if (m.item() != null) {
				dev.minigames.chat.ItemCard it = m.item();
				int nameW = font().width(it.name()) + (it.count() > 1 ? font().width("  x" + it.count()) : 0);
				String sub = itemSubline(it);
				b.itemW = Math.min(textW, Math.max(110, Math.max(nameW, font().width(sub)) + 30));
				b.itemTop = hh + 1;
				hh += ITEM_H + 3;
			}
			b.h = hh + 1;
			yy += b.h;
			blocks.add(b);
			prev = m;
		}
		contentH = yy;
		// new messages while scrolled up: keep the view where it is and offer a jump to the bottom
		if (laidVersion != -1 && laidWidth == listW && blocks.size() > 0) {
			Block last = blocks.get(blocks.size() - 1);
			boolean appended = !last.m.id().equals(oldLast) && blocks.size() >= oldCount;
			if (appended && last.mine) {
				scrollTarget = 0;
			} else if (appended && scrollTarget > 1) {
				scrollTarget += contentH - oldH;
				scroll += contentH - oldH;
				newPill = true;
			}
		}
		laidVersion = c.version();
		laidWidth = listW;
	}

	/** Wraps text into runs and emoji, returns the number of lines. */
	private int wrap(Block b, String text, int maxW, int baseColor) {
		Font font = font();
		String meTag = "@" + MinigamesState.myName().toLowerCase(Locale.ROOT);
		int line = 0, cx = 0;
		StringBuilder run = new StringBuilder();
		int runX = 0, runColor = baseColor;
		for (Emojis.Seg seg : Emojis.parse(text)) {
			if (seg instanceof Emojis.Icon icon) {
				if (cx > 0 && cx + Emojis.SIZE > maxW) {
					line = flushRun(b, run, line, runX, runColor) + 1;
					cx = 0;
				} else {
					flushRun(b, run, line, runX, runColor);
				}
				b.icons.add(new int[] {icon.emoji(), cx, line});
				cx += Emojis.SIZE + 1;
				runX = cx;
				continue;
			}
			String s = ((Emojis.Text) seg).text();
			// words with their trailing spaces
			int i = 0;
			while (i < s.length()) {
				int j = i;
				while (j < s.length() && s.charAt(j) != ' ') j++;
				while (j < s.length() && s.charAt(j) == ' ') j++;
				String word = s.substring(i, j);
				i = j;
				String bare = word.stripTrailing();
				int color = baseColor;
				String lw = bare.toLowerCase(Locale.ROOT);
				if (lw.startsWith(meTag) && (lw.length() == meTag.length() || !ChatState.isNameChar(lw.charAt(meTag.length())))) color = Theme.AMBER;
				int ww = font.width(word), bw = font.width(bare);
				if (cx > 0 && cx + bw > maxW) {
					flushRun(b, run, line, runX, runColor);
					line++;
					cx = 0;
					runX = 0;
					if (word.isBlank()) continue;
				}
				if (bw > maxW) {
					// one very long word: break it by characters
					flushRun(b, run, line, runX, runColor);
					runX = cx;
					runColor = color;
					for (int k = 0; k < word.length(); ) {
						int cp = word.codePointAt(k);
						String ch = new String(Character.toChars(cp));
						int chw = font.width(ch);
						if (cx > 0 && cx + chw > maxW) {
							flushRun(b, run, line, runX, runColor);
							line++;
							cx = 0;
							runX = 0;
						}
						run.append(ch);
						cx += chw;
						k += Character.charCount(cp);
					}
					continue;
				}
				if (color != runColor) {
					flushRun(b, run, line, runX, runColor);
					runX = cx;
					runColor = color;
				}
				if (run.isEmpty()) runX = cx;
				run.append(word);
				cx += ww;
			}
		}
		flushRun(b, run, line, runX, runColor);
		return line + 1;
	}

	private static int flushRun(Block b, StringBuilder run, int line, int x, int color) {
		if (!run.isEmpty()) {
			b.runs.add(new Run(line, x, run.toString(), color));
			run.setLength(0);
		}
		return line;
	}

	private static String when(long at) {
		ZonedDateTime t = Instant.ofEpochMilli(at).atZone(ZoneId.systemDefault());
		return t.toLocalDate().equals(LocalDate.now()) ? TIME.format(t) : DAY.format(t);
	}

	// ----- drawing -----

	void draw(Gfx g) {
		ChatState c = chat();
		c.markViewed();
		input.setTextColor(Theme.TEXT);
		gifSearch.setTextColor(Theme.TEXT);
		Font font = font();
		layout();
		input.visible = bigGif == null; // the box would show through the enlarged GIF's backdrop
		int mx = screen.mouseX, my = screen.mouseY;
		boolean popupMouse = (gifOpen && inside(mx, my, gifX, gifY, gifW, gifH)) || (emojiOpen && inside(mx, my, emX, emY, emW, emH)) || bigGif != null;

		Theme.card(g, listX, listY, listW, listH, 10, Theme.SURFACE, Theme.SURFACE_EDGE);
		int viewTop = listY + PAD, viewH = listH - PAD * 2;
		float maxScroll = Math.max(0, contentH - viewH);
		scrollTarget = Math.max(0, Math.min(maxScroll, scrollTarget));
		scroll = Theme.approach(scroll, scrollTarget, screen.dt, 18f);
		if (Math.abs(scroll - scrollTarget) < 0.5f) scroll = scrollTarget;
		if (scrollTarget < 2) newPill = false;
		int base = viewTop + viewH - contentH + Math.round(scroll);

		if (blocks.isEmpty()) {
			Theme.textCentered(g, font, online() ? "No messages yet. Say hi!" : "Chat needs the relay", listX + listW / 2, listY + listH / 2 - 10, Theme.TEXT_DIM);
			Theme.textCentered(g, font, Theme.fit(font, "Friends on any server see this room. Try :fire: or /msg Name", listW - 20),
					listX + listW / 2, listY + listH / 2 + 4, Theme.TEXT_FAINT);
		}

		boolean mouseInList = !popupMouse && inside(mx, my, listX, listY, listW, listH);
		int first = 0;
		while (first < blocks.size() && base + blocks.get(first).y + blocks.get(first).h < viewTop) first++;
		int last = first;
		while (last < blocks.size() && base + blocks.get(last).y <= viewTop + viewH) last++;
		int left = listX + PAD + 4;

		g.enableScissor(listX + 1, listY + 2, listX + listW - 1, listY + listH - 2);
		// 1. tints behind my messages, mentions and DMs, and GIF placeholders: one element
		Theme.beginBatch();
		for (int i = first; i < last; i++) {
			Block b = blocks.get(i);
			int by = base + b.y;
			int tint = b.m.win() ? Theme.alpha(Theme.AMBER, 0.09f) : b.mention ? Theme.alpha(Theme.AMBER, 0.13f) : b.mine ? Theme.alpha(Theme.ACCENT, 0.13f)
					: b.m.dm() ? Theme.alpha(Theme.ACCENT_HOVER, 0.08f) : 0;
			if (tint != 0) {
				Theme.roundRect(g, listX + 3, by - 1, listW - 6, b.h + 1, 5, tint);
				if (b.mention) Theme.roundRect(g, listX + 3, by, 2, b.h - 1, 1, Theme.AMBER);
			}
			if (b.m.gif() != null) {
				GifCache.Entry e = GifCache.get(b.m.gif().full(), false);
				if (e.phase() != GifCache.Phase.FAILED) Theme.roundRect(g, left, by + b.gifTop, b.gifW, b.gifH, 4, Theme.PLACEHOLDER);
			}
			if (b.m.item() != null) {
				dev.minigames.chat.ItemCard it = b.m.item();
				int iy = by + b.itemTop;
				boolean ih = mouseInList && inside(mx, my, left, iy, b.itemW, ITEM_H);
				int edge = Theme.lerp(Theme.SURFACE_EDGE, Theme.rarity(it.rarity()), it.rarity().equals("common") ? 0.15f : 0.45f);
				Theme.card(g, left, iy, b.itemW, ITEM_H, 6, ih ? Theme.SURFACE_HOVER : Theme.PANEL, ih ? Theme.lerp(edge, Theme.EDGE_HOVER, 0.5f) : edge);
				if (it.damaged()) {
					float d = it.durability();
					Theme.roundRect(g, left + 4, iy + ITEM_H - 4, 16, 2, 0, 0xFF000000);
					Theme.roundRect(g, left + 4, iy + ITEM_H - 4, Math.max(1, Math.round(16 * d)), 2, 0, durabilityColor(d));
				}
			}
		}
		Theme.endBatch(g);

		// 2. text
		for (int i = first; i < last; i++) {
			Block b = blocks.get(i);
			int by = base + b.y;
			boolean hov = mouseInList && my >= by - 1 && my < by + b.h;
			if (b.header) {
				String name = b.m.from();
				int nc = b.m.fromColor();
				int nw = font.width(name);
				boolean nameHov = mouseInList && !b.mine && inside(mx, my, left - 1, by + 1, nw + 2, 10);
				Theme.text(g, font, name, left, by + 2, nameHov ? Theme.lerp(nc, 0xFFFFFFFF, 0.4f) : nc);
				if (nameHov) {
					g.fill(left, by + 11, left + nw, by + 12, Theme.alpha(nc, 0.7f));
					screen.hint("Click to see " + name + "'s profile");
				}
				if (!b.mine && mouseInList) clickRect(left - 1, by + 1, nw + 2, 10, () -> ProfileScreen.open(name));
				int lx = left + nw + 4;
				if (!b.m.title().isEmpty()) {
					String tl = b.m.title();
					Theme.text(g, font, tl, lx, by + 2, 0xFFE9C46A);
					lx += font.width(tl) + 4;
				}
				if (b.m.dm()) {
					String label = b.mine ? "→ " + b.m.to() : "→ you";
					Theme.text(g, font, label, lx, by + 2, dmColor());
					lx += font.width(label) + 4;
				}
				if (b.mention) Theme.text(g, font, "@ you", lx, by + 2, Theme.lerp(Theme.AMBER, Theme.TEXT_FAINT, 0.3f));
			}
			if (hov && !b.m.system()) {
				String t = when(b.m.at());
				Theme.text(g, font, t, listX + listW - PAD - 4 - font.width(t), by + 2, Theme.TEXT_FAINT);
			}
			int ty = by + b.textTop;
			for (Run r : b.runs) Theme.text(g, font, r.text(), left + r.x(), ty + r.line() * LINE_H + 2, r.color());
			if (b.m.gif() != null) {
				GifCache.Entry e = GifCache.get(b.m.gif().full(), false);
				int gx = left, gy = by + b.gifTop;
				if (e.phase() == GifCache.Phase.FAILED) {
					String title = Theme.fit(font, b.m.gif().title().isEmpty() ? "GIF" : b.m.gif().title(), listW - PAD * 2 - 30);
					String label = "[GIF] " + title;
					int lw = font.width(label);
					boolean lh = mouseInList && inside(mx, my, gx, gy, lw, 10);
					Theme.text(g, font, label, gx, gy + 1, lh ? Theme.ACCENT_HOVER : linkColor());
					g.fill(gx, gy + 10, gx + lw, gy + 11, Theme.alpha(lh ? Theme.ACCENT_HOVER : linkColor(), 0.8f));
					if (lh) screen.hint("Couldn't load this GIF. Click to try again.");
					if (mouseInList) clickRect(gx, gy, lw, 11, () -> GifCache.retry(b.m.gif().full(), false));
				} else if (e.phase() == GifCache.Phase.LOADING) {
					String dots = ".".repeat((int) ((MinigamesClient.now() / 350) % 4));
					Theme.textCentered(g, font, "GIF" + dots, gx + b.gifW / 2, gy + b.gifH / 2 - 4, Theme.TEXT_FAINT);
				}
			}
			if (b.m.item() != null) {
				dev.minigames.chat.ItemCard it = b.m.item();
				int ix = left + 23, iy = by + b.itemTop;
				String name = Theme.fit(font, it.name(), b.itemW - 30 - (it.count() > 1 ? font.width("  x" + it.count()) : 0));
				Theme.text(g, font, name, ix, iy + 4, Theme.rarity(it.rarity()));
				if (it.count() > 1) Theme.text(g, font, "x" + it.count(), ix + font.width(name) + 4, iy + 4, Theme.TEXT_DIM);
				Theme.text(g, font, Theme.fit(font, itemSubline(it), b.itemW - 28), ix, iy + 14, Theme.TEXT_FAINT);
				if (mouseInList && inside(mx, my, left, iy, b.itemW, ITEM_H)) {
					hoveredItem = it;
					screen.hint("Click to open the item");
				}
				if (mouseInList) {
					String from = b.m.from();
					clickRect(left, iy, b.itemW, ITEM_H,
							() -> dev.minigames.mc.Mc.setScreen(new ItemPopupScreen(dev.minigames.mc.Mc.screen(), it, from)));
				}
			}
		}

		// 3. emoji, all in one element
		EmojiAtlas.begin();
		for (int i = first; i < last; i++) {
			Block b = blocks.get(i);
			int ty = base + b.y + b.textTop;
			for (int[] ic : b.icons) EmojiAtlas.draw(g, ic[0], left + ic[1], ty + ic[2] * LINE_H, Emojis.SIZE);
		}
		EmojiAtlas.end(g);

		// 3b. item icons
		for (int i = first; i < last; i++) {
			Block b = blocks.get(i);
			if (b.m.item() != null) g.item(dev.minigames.chat.ItemShare.icon(b.m.item()), left + 4, base + b.y + b.itemTop + 3);
		}

		// 4. GIFs
		boolean animate = MinigamesClient.config().playGifs;
		for (int i = first; i < last; i++) {
			Block b = blocks.get(i);
			if (b.m.gif() == null) continue;
			GifCache.Entry e = GifCache.get(b.m.gif().full(), false);
			int gx = left, gy = base + b.y + b.gifTop;
			if (GifCache.draw(g, e, gx, gy, b.gifW, b.gifH, animate) && mouseInList && inside(mx, my, gx, gy, b.gifW, b.gifH)) {
				ChatState.Gif gif = b.m.gif();
				screen.hint(gif.title().isEmpty() ? "Click to enlarge" : Theme.fit(font, gif.title(), 220));
				clickRect(gx, gy, b.gifW, b.gifH, () -> bigGif = gif);
			}
		}
		g.disableScissor();
		if (hoveredItem != null) {
			g.setComponentTooltipForNextFrame(font, dev.minigames.chat.ItemShare.tooltip(hoveredItem, false), screen.rawMouseX, screen.rawMouseY);
			hoveredItem = null;
		}

		// scrollbar and the "New messages" pill
		if (maxScroll > 0) {
			int thumbH = Math.max(14, Math.round(viewH * (viewH / (float) contentH)));
			float fromTop = (maxScroll - scroll) / maxScroll;
			int thumbY = viewTop + Math.round((viewH - thumbH) * fromTop);
			Theme.roundRect(g, listX + listW - 5, thumbY, 2, thumbH, 1, Theme.SURFACE_EDGE);
		}
		if (newPill) {
			String label = "New messages ↓";
			int pw = font.width(label) + 16, ph = 14;
			int px = listX + (listW - pw) / 2, py = listY + listH - ph - 6;
			screen.button(g, "chat:newpill", label, px, py, pw, ph, UiScreen.Style.PRIMARY, true, () -> {
				scrollTarget = 0;
				newPill = false;
			});
		}

		drawInput(g);
		if (colW > 0) drawPlayers(g);
	}

	private dev.minigames.chat.ItemCard hoveredItem;

	/** Count and durability under an item card's name, or its first tooltip line. */
	private static String itemSubline(dev.minigames.chat.ItemCard it) {
		if (it.maxDamage() > 0) return "Durability " + (it.maxDamage() - it.damage()) + " / " + it.maxDamage();
		if (!it.lines().isEmpty()) return it.lines().get(0);
		return it.id();
	}

	private static int durabilityColor(float d) {
		return ThemePreset.fromHsb(d / 3f, 1f, 1f);
	}

	/** Direct message labels. */
	private static int dmColor() {
		return Theme.lerp(Theme.ACCENT_HOVER, Theme.TEXT, 0.35f);
	}

	/** Underlined text links such as a GIF that failed to load. */
	private static int linkColor() {
		return Theme.lerp(Theme.ACCENT_HOVER, Theme.X_COLOR, 0.4f);
	}

	private void clickRect(int cx, int cy, int cw, int ch, Runnable r) {
		int y0 = Math.max(cy, listY), y1 = Math.min(cy + ch, listY + listH);
		if (y1 > y0) screen.clickable(cx, y0, cw, y1 - y0, r);
	}

	private void drawInput(Gfx g) {
		Font font = font();
		long now = MinigamesClient.now();
		boolean on = online();
		boolean focused = input.isFocused();
		float flash = Theme.clamp(1 - (now - offlineFlashAt) / 600f);
		int edge = focused ? Theme.ACCENT : Theme.SURFACE_EDGE;
		if (flash > 0) edge = Theme.lerp(edge, Theme.RED, flash);
		Theme.card(g, inputX, inputY, inputW, INPUT_H, 8, Theme.SURFACE, edge);
		screen.clickable(inputX, inputY, inputW, INPUT_H, this::focusInput);
		String dm = dmTarget();
		dev.minigames.mc.Mc.setHint(input, !on ? "Offline  ·  type now, send when back"
				: "Message everyone  ·  /msg Name for a DM");

		// emoji and GIF buttons
		float eh = screen.hoverAnim("chat:emojibtn", screen.isHovered(emojiBtnX, inputY, 20, INPUT_H) || emojiOpen);
		Theme.card(g, emojiBtnX, inputY, 20, INPUT_H, 8, Theme.lerp(Theme.SURFACE, Theme.SURFACE_HOVER, eh), Theme.lerp(Theme.SURFACE_EDGE, Theme.EDGE_HOVER, eh));
		EmojiAtlas.draw(g, Emojis.byCode("smile"), emojiBtnX + 5, inputY + 5 - Math.round(eh), Emojis.SIZE);
		screen.clickable(emojiBtnX, inputY, 20, INPUT_H, () -> {
			emojiOpen = !emojiOpen;
			if (emojiOpen) setGifOpen(false);
			focusInput();
		});
		if (screen.isHovered(emojiBtnX, inputY, 20, INPUT_H)) screen.hint("Emoji");

		// "show my held item" button
		net.minecraft.world.item.ItemStack held = Minecraft.getInstance().player == null ? net.minecraft.world.item.ItemStack.EMPTY
				: Minecraft.getInstance().player.getMainHandItem();
		boolean itemHov = screen.isHovered(itemBtnX, inputY, 20, INPUT_H);
		float ih = screen.hoverAnim("chat:itembtn", itemHov);
		Theme.card(g, itemBtnX, inputY, 20, INPUT_H, 8, Theme.lerp(Theme.SURFACE, Theme.SURFACE_HOVER, ih), Theme.lerp(Theme.SURFACE_EDGE, Theme.EDGE_HOVER, ih));
		if (!held.isEmpty()) {
			g.item(held, itemBtnX + 2, inputY + 2 - Math.round(ih));
		} else {
			Theme.textCentered(g, font, "+", itemBtnX + 10, inputY + 6 - Math.round(ih), Theme.TEXT_FAINT);
		}
		if (itemHov) screen.hint(held.isEmpty() ? "Hold an item to show it in chat (/show)"
				: "Show your " + held.getHoverName().getString() + (dm != null ? " to " + dm : "") + " (/show)");
		screen.clickable(itemBtnX, inputY, 20, INPUT_H, this::shareHeld);

		boolean gifs = chat().gifsEnabled() && on;
		screen.button(g, "chat:gifbtn", "GIF", gifBtnX, inputY, 30, INPUT_H, gifOpen ? UiScreen.Style.PRIMARY : UiScreen.Style.SECONDARY, gifs,
				() -> setGifOpen(!gifOpen));
		if (screen.isHovered(gifBtnX, inputY, 30, INPUT_H)) {
			screen.hint(!on ? "GIFs need the relay" : gifs ? (dm != null ? "Send a GIF to " + dm : "Send a GIF") : "GIFs are off on this relay");
		}
		if (!gifs && gifOpen) setGifOpen(false);

		// counter near the limit, or the Offline / too long hints, in a small pill above the box
		int len = ChatState.length(ChatState.body(input.getValue()));
		String tag = null;
		int tagColor = Theme.TEXT_DIM;
		if (!on && !input.getValue().isBlank()) {
			tag = "Offline";
			tagColor = Theme.RED;
		} else if (len >= 200) {
			tag = len + " / " + ChatState.MAX_LEN;
			float lf = Theme.clamp(1 - (now - longFlashAt) / 600f);
			tagColor = len > ChatState.MAX_LEN ? Theme.lerp(Theme.RED, 0xFFFFFFFF, lf * 0.5f) : len > 240 ? Theme.AMBER : Theme.TEXT_DIM;
		} else if (dm != null) {
			tag = "DM to " + dm;
			tagColor = dmColor();
		}
		if (tag != null) {
			int tw = font.width(tag) + 12;
			int tx = inputX + inputW - tw - 4, ty = inputY - 13;
			Theme.card(g, tx, ty, tw, 12, 6, Theme.TOOLTIP, Theme.SURFACE_EDGE);
			Theme.text(g, font, tag, tx + 6, ty + 2, tagColor);
		}
	}

	private void drawPlayers(Gfx g) {
		Font font = font();
		List<MinigamesState.Player> players = MinigamesClient.state().online();
		Theme.card(g, colX, y, colW, h, 10, Theme.SURFACE, Theme.SURFACE_EDGE);
		String head = online() ? "ONLINE  ·  " + (players.size() + 1) : "OFFLINE";
		Theme.text(g, font, Theme.fit(font, head, colW - 12), colX + 7, y + 7, Theme.TEXT_FAINT);
		int ry = y + 20;
		int rowH = 13;
		int maxRows = (h - 26) / rowH;
		if (online()) {
			// me first, then the others
			String me = MinigamesState.myName();
			Theme.dot(g, colX + 10, ry + 4, 2, ChatState.nameColor(me));
			Theme.text(g, font, Theme.fit(font, me + " (you)", colW - 24), colX + 16, ry, Theme.TEXT_DIM);
			ry += rowH;
			int shown = 1;
			for (MinigamesState.Player p : players) {
				if (shown >= maxRows - 1 && players.size() - (shown - 1) > 1) {
					Theme.text(g, font, "+" + (players.size() - (shown - 1)) + " more", colX + 16, ry, Theme.TEXT_FAINT);
					break;
				}
				boolean hov = screen.isHovered(colX + 3, ry - 2, colW - 6, rowH) && !(gifOpen || emojiOpen);
				float hv = screen.hoverAnim("chat:p:" + p.name(), hov);
				if (hv > 0.01f) Theme.roundRect(g, colX + 3, ry - 2, colW - 6, rowH, 4, Theme.alpha(Theme.SURFACE_HOVER, hv));
				int nc = ChatState.nameColor(p.name());
				Theme.dot(g, colX + 10, ry + 4, 2, nc);
				Theme.text(g, font, Theme.fit(font, p.name(), colW - 24), colX + 16, ry, Theme.lerp(Theme.TEXT, nc, hv * 0.5f));
				String name = p.name();
				screen.clickable(colX + 3, ry - 2, colW - 6, rowH, () -> ProfileScreen.open(name));
				if (hov) screen.hint("See " + name + "'s profile");
				ry += rowH;
				shown++;
			}
			if (players.isEmpty()) Theme.text(g, font, Theme.fit(font, "Nobody else yet", colW - 14), colX + 7, ry + 2, Theme.TEXT_FAINT);
		} else {
			Theme.text(g, font, Theme.fit(font, "Reconnecting...", colW - 14), colX + 7, ry, Theme.TEXT_FAINT);
		}
	}

	// ----- pickers, drawn over everything -----

	void drawPopups(Gfx g) {
		if (emojiOpen) drawEmojiPicker(g);
		if (gifOpen) drawGifPicker(g);
		if (bigGif != null) drawBigGif(g);
	}

	private void blocker(int bx, int by, int bw, int bh, Runnable outside) {
		// a click outside closes the picker; inside, empty space does nothing
		screen.clickable(-10000, -10000, 30000, 30000, outside);
		screen.clickable(bx, by, bw, bh, () -> {
		});
	}

	private void drawEmojiPicker(Gfx g) {
		Font font = font();
		blocker(emX, emY, emW, emH, () -> emojiOpen = false);
		Theme.shadow(g, emX, emY, emW, emH, 10, 0.8f);
		Theme.card(g, emX, emY, emW, emH, 10, Theme.PANEL, Theme.PANEL_EDGE);
		String hovered = null;
		int gx = emX + 5, gy = emY + 5;
		Theme.beginBatch();
		for (int i = 0; i < Emojis.count(); i++) {
			int cx = gx + (i % EMOJI_COLS) * EMOJI_CELL, cy = gy + (i / EMOJI_COLS) * EMOJI_CELL;
			if (screen.isHovered(cx, cy, EMOJI_CELL, EMOJI_CELL)) {
				Theme.roundRect(g, cx, cy, EMOJI_CELL, EMOJI_CELL, 4, Theme.SURFACE_HOVER);
				hovered = Emojis.get(i).code();
			}
		}
		Theme.endBatch(g);
		EmojiAtlas.begin();
		for (int i = 0; i < Emojis.count(); i++) {
			int cx = gx + (i % EMOJI_COLS) * EMOJI_CELL, cy = gy + (i / EMOJI_COLS) * EMOJI_CELL;
			EmojiAtlas.draw(g, i, cx + (EMOJI_CELL - Emojis.SIZE) / 2f, cy + (EMOJI_CELL - Emojis.SIZE) / 2f, Emojis.SIZE);
			String code = Emojis.get(i).code();
			screen.clickable(cx, cy, EMOJI_CELL, EMOJI_CELL, () -> {
				// keeps the picker open, for several in a row
				focusInput();
				input.insertText(code);
			});
		}
		EmojiAtlas.end(g);
		Theme.text(g, font, hovered != null ? hovered : "Pick an emoji", emX + 7, emY + emH - 12, hovered != null ? Theme.TEXT : Theme.TEXT_FAINT);
	}

	private void drawGifPicker(Gfx g) {
		Font font = font();
		ChatState c = chat();
		long now = MinigamesClient.now();
		if (searchAt > 0 && now >= searchAt) {
			searchAt = -1;
			gifScrollTarget = gifScroll = 0;
			c.searchGifs(gifSearch.getValue(), false);
		}
		blocker(gifX, gifY, gifW, gifH, () -> setGifOpen(false));
		Theme.shadow(g, gifX, gifY, gifW, gifH, 10, 0.8f);
		Theme.card(g, gifX, gifY, gifW, gifH, 10, Theme.PANEL, Theme.PANEL_EDGE);
		Theme.card(g, gifX + 6, gifY + 6, gifW - 12, 18, 8, Theme.SURFACE, gifSearch.isFocused() ? Theme.ACCENT : Theme.SURFACE_EDGE);
		screen.clickable(gifX + 6, gifY + 6, gifW - 12, 18, () -> {
			input.setFocused(false);
			gifSearch.setFocused(true);
			screen.setFocused(gifSearch);
		});

		int cols = 4, gap = 4;
		int gridX = gifX + 6, gridY = gifY + 28, gridW = gifW - 12, gridH = gifH - 28 - 14;
		int cellW = (gridW - 6 - gap * (cols - 1)) / cols, cellH = Math.round(cellW * 0.78f);
		List<ChatState.Gif> items = c.gifResults();
		int rows = (items.size() + cols - 1) / cols;
		int contentH = rows * (cellH + gap);
		float maxScroll = Math.max(0, contentH - gridH);
		gifScrollTarget = Math.max(0, Math.min(maxScroll, gifScrollTarget));
		gifScroll = Theme.approach(gifScroll, gifScrollTarget, screen.dt, 20f);
		// near the end: load the next page
		if (c.gifMore() && !c.gifSearching() && gifScrollTarget >= maxScroll - cellH && searchAt < 0) c.searchGifs(gifSearch.getValue(), true);

		boolean animate = MinigamesClient.config().playGifs;
		g.enableScissor(gridX, gridY, gridX + gridW, gridY + gridH);
		int top = gridY - Math.round(gifScroll);
		Theme.beginBatch();
		for (int i = 0; i < items.size(); i++) {
			int cx = gridX + (i % cols) * (cellW + gap), cy = top + (i / cols) * (cellH + gap);
			if (cy + cellH < gridY || cy > gridY + gridH) continue;
			boolean hov = screen.isHovered(cx, cy, cellW, cellH) && screen.mouseY >= gridY && screen.mouseY < gridY + gridH;
			Theme.roundRect(g, cx - 1, cy - 1, cellW + 2, cellH + 2, 5, hov ? Theme.ACCENT : Theme.PLACEHOLDER);
		}
		Theme.endBatch(g);
		String hoverTitle = null;
		for (int i = 0; i < items.size(); i++) {
			ChatState.Gif gif = items.get(i);
			int cx = gridX + (i % cols) * (cellW + gap), cy = top + (i / cols) * (cellH + gap);
			if (cy + cellH < gridY || cy > gridY + gridH) continue;
			GifCache.Entry e = GifCache.get(gif.preview(), true);
			if (!GifCache.drawCropped(g, e, cx, cy, cellW, cellH, animate)) {
				String label = e.phase() == GifCache.Phase.FAILED ? Theme.fit(font, gif.title().isEmpty() ? "GIF" : gif.title(), cellW - 4) : "...";
				Theme.textCentered(g, font, label, cx + cellW / 2, cy + cellH / 2 - 4, Theme.TEXT_FAINT);
			}
			boolean inGrid = screen.mouseY >= gridY && screen.mouseY < gridY + gridH;
			if (inGrid && screen.isHovered(cx, cy, cellW, cellH)) hoverTitle = gif.title();
			if (inGrid) {
				int y0 = Math.max(cy, gridY), y1 = Math.min(cy + cellH, gridY + gridH);
				if (y1 > y0) screen.clickable(cx, y0, cellW, y1 - y0, () -> {
					if (chat().sendGif(gif, dmTarget())) {
						scrollTarget = 0;
						setGifOpen(false);
						focusInput();
					}
				});
			}
		}
		g.disableScissor();
		if (maxScroll > 0) {
			int thumbH = Math.max(14, Math.round(gridH * (gridH / (float) contentH)));
			int thumbY = gridY + Math.round((gridH - thumbH) * (gifScroll / maxScroll));
			Theme.roundRect(g, gridX + gridW - 3, thumbY, 2, thumbH, 1, Theme.SURFACE_EDGE);
		}

		String status;
		int statusColor = Theme.TEXT_FAINT;
		if (!c.gifError().isEmpty()) {
			status = c.gifError();
			statusColor = Theme.errorText();
		} else if (c.gifSearching()) {
			status = "Loading" + ".".repeat((int) ((now / 350) % 4));
		} else if (items.isEmpty()) {
			status = c.gifQuery().isEmpty() ? "Nothing trending" : "No GIFs found";
		} else {
			status = hoverTitle != null && !hoverTitle.isEmpty() ? hoverTitle : c.gifQuery().isEmpty() ? "Trending" : "Results for \"" + c.gifQuery() + "\"";
		}
		String powered = "Powered by KLIPY";
		int pw = font.width(powered);
		Theme.text(g, font, powered, gifX + gifW - 7 - pw, gifY + gifH - 12, Theme.TEXT_FAINT);
		Theme.text(g, font, Theme.fit(font, status, gifW - 20 - pw), gifX + 7, gifY + gifH - 12, statusColor);
	}

	private void drawBigGif(Gfx g) {
		Font font = font();
		ChatState.Gif gif = bigGif;
		screen.clickable(-10000, -10000, 30000, 30000, () -> bigGif = null);
		int[] p = screen.panelRect();
		g.fill(p[0] + 1, p[1] + 1, p[0] + p[2] - 1, p[1] + p[3] - 1, Theme.BACKDROP_TOP);
		GifCache.Entry e = GifCache.get(gif.full(), false);
		int gw = e.width() > 0 ? e.width() : Math.max(1, gif.full().w()), gh = e.height() > 0 ? e.height() : Math.max(1, gif.full().h());
		int maxW = Math.min(p[2] - 40, 360), maxH = p[3] - 60;
		float s = Math.min(2.5f, Math.min(maxW / (float) gw, maxH / (float) gh));
		int dw = Math.max(16, Math.round(gw * s)), dh = Math.max(16, Math.round(gh * s));
		int dx = p[0] + (p[2] - dw) / 2, dy = p[1] + (p[3] - dh) / 2 - 6;
		Theme.shadow(g, dx - 4, dy - 4, dw + 8, dh + 8, 8, 1f);
		Theme.card(g, dx - 4, dy - 4, dw + 8, dh + 8, 8, Theme.PANEL, Theme.PANEL_EDGE);
		if (!GifCache.draw(g, e, dx, dy, dw, dh, MinigamesClient.config().playGifs)) {
			Theme.textCentered(g, font, e.phase() == GifCache.Phase.FAILED ? "Couldn't load this GIF" : "Loading...", dx + dw / 2, dy + dh / 2 - 4, Theme.TEXT_DIM);
		}
		String title = gif.title().isEmpty() ? "GIF" : gif.title();
		Theme.textCentered(g, font, Theme.fit(font, title, p[2] - 40), p[0] + p[2] / 2, dy + dh + 8, Theme.TEXT_DIM);
		Theme.textCentered(g, font, "Click anywhere to close  ·  Powered by KLIPY", p[0] + p[2] / 2, dy + dh + 20, Theme.TEXT_FAINT);
	}
}
