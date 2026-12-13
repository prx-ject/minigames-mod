package dev.minigames.ui;

import java.util.ArrayDeque;
import java.util.Deque;

import dev.minigames.MinigamesClient;
import dev.minigames.MinigamesConfig;
import dev.minigames.chat.ChatState;
import dev.minigames.chat.GifCache;
import dev.minigames.mc.Gfx;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;

/**
 * GIFs sent to Minigames chat play for a few seconds in the top left of the screen, so nobody has to open
 * the menu to see them. One at a time; a few more wait their turn.
 */
public final class GifHud {
	private static final long SHOW_MS = 7000, LOAD_MS = 10_000;
	private static final int MAX_W = 128, MAX_H = 96, QUEUE = 3;

	private record Item(String from, ChatState.Gif gif, long addedAt) {
	}

	private static final Deque<Item> QUEUE_ = new ArrayDeque<>();
	private static long shownAt;

	private GifHud() {
	}

	/** A GIF just arrived in chat. */
	public static void push(String from, ChatState.Gif gif) {
		MinigamesConfig cfg = MinigamesClient.config();
		if (cfg == null || !cfg.gifsOnScreen || gif == null || gif.full() == null) return;
		if (QUEUE_.size() >= QUEUE) QUEUE_.pollLast(); // keep the one showing, drop the oldest waiting
		QUEUE_.addLast(new Item(from, gif, MinigamesClient.now()));
	}

	/** The link of the GIF on screen now, so closing the menu doesn't free it. */
	public static String currentUrl() {
		Item it = QUEUE_.peekFirst();
		return it == null ? null : it.gif().full().url();
	}

	public static void render(Gfx g) {
		Item it = QUEUE_.peekFirst();
		if (it == null) return;
		MinigamesConfig cfg = MinigamesClient.config();
		Minecraft mc = Minecraft.getInstance();
		long now = MinigamesClient.now();
		if (cfg == null || !cfg.gifsOnScreen || cfg.doNotDisturb) {
			QUEUE_.clear();
			shownAt = 0;
			return;
		}
		GifCache.Entry e = GifCache.get(it.gif().full(), false);
		if (e.phase() == GifCache.Phase.FAILED || (e.phase() == GifCache.Phase.LOADING && now - it.addedAt() > LOAD_MS)) {
			next();
			return;
		}
		if (e.phase() != GifCache.Phase.READY || e.width() <= 0 || e.height() <= 0) return;
		if (shownAt == 0) shownAt = now;
		long age = now - shownAt;
		if (age > SHOW_MS) {
			next();
			return;
		}

		float shown = Theme.easeOut(age / 260f) * (1 - Theme.easeOut((age - (SHOW_MS - 300)) / 300f));
		if (shown <= 0.01f) return;
		float scale = Math.min(MAX_W / (float) e.width(), MAX_H / (float) e.height());
		int gw = Math.max(16, Math.round(e.width() * scale)), gh = Math.max(16, Math.round(e.height() * scale));
		Font font = mc.font;
		int w = gw + 12, h = gh + 24;
		int x = 8 - Math.round((1 - shown) * (w + 8)), y = 8;
		if (cfg.experimentalUi && NoticeHud.stackRight() > 0) {
			// with the other pop-ups: under the notices, sliding in from the right
			int right = NoticeHud.stackRight();
			x = right - w + Math.round((1 - shown) * (w + 8));
			y = Math.min(NoticeHud.stackY(), Math.max(8, g.guiHeight() - 110 - h));
		}
		Theme.shadow(g, x, y, w, h, 8, shown);
		Theme.card(g, x, y, w, h, 8, Theme.PANEL, Theme.PANEL_EDGE);
		Theme.dot(g, x + 10, y + 10, 3, ChatState.nameColor(it.from()));
		Theme.text(g, font, Theme.fit(font, it.from(), w - 24), x + 17, y + 6, Theme.TEXT);
		GifCache.draw(g, e, x + 6, y + 18, gw, gh, cfg.playGifs);
		float left = 1 - Theme.clamp(age / (float) SHOW_MS);
		Theme.roundRect(g, x + 8, y + h - 3, Math.round((w - 16) * left), 1, 0, Theme.alpha(ChatState.nameColor(it.from()), 0.6f));
	}

	private static void next() {
		QUEUE_.pollFirst();
		shownAt = 0;
	}
}
