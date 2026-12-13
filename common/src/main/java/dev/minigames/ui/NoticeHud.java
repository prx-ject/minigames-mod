package dev.minigames.ui;

import java.util.List;

import dev.minigames.MinigamesClient;
import dev.minigames.MinigamesState;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import dev.minigames.mc.Gfx;

/** Small pop-ups in the top right corner for invites and moves. */
public final class NoticeHud {
	private static final int LIFETIME = 7000;

	private NoticeHud() {
	}

	/** Where this frame's notices ended (the next free spot under them) and their right edge, for GIF pop-ups. */
	private static int stackY = 8, stackRight = -1;

	static int stackY() {
		return stackY;
	}

	static int stackRight() {
		return stackRight;
	}

	public static void render(Gfx g) {
		List<MinigamesState.Notice> notices = MinigamesClient.state().notices();
		Minecraft mc = Minecraft.getInstance();
		Font font = mc.font;
		int screenW = g.guiWidth();
		long now = MinigamesClient.now();

		int screenH = g.guiHeight();
		// keep clear of Minecraft's chat and the hotbar at the bottom
		int bottom = Math.max(screenH / 2, screenH - 110);
		int y = Overlay.noticeTop(), right = screenW - 8;
		if (y + 30 > bottom && Overlay.pinLeft() > 0) {
			// a pinned match fills the corner: go beside it instead of under it
			y = 8;
			right = Overlay.pinLeft() - 6;
		}
		stackY = y;
		stackRight = right;
		if (notices.isEmpty()) return;
		int maxW = Math.min(200, right - 8);
		if (maxW < 80) return;
		for (int i = notices.size() - 1; i >= 0; i--) {
			MinigamesState.Notice n = notices.get(i);
			long age = now - n.createdAt();
			float in = Theme.easeOut(age / 260f);
			float out = Theme.easeOut((age - (LIFETIME - 300)) / 300f);
			float shown = in * (1 - out);

			int w = Math.max(font.width(n.title()), font.width(n.body())) + 30;
			w = Math.min(w, maxW);
			int h = 30;
			if (y + h > bottom) break; // no room: older notices wait their turn off screen
			int x = right - Math.round(w * shown) + Math.round((1 - shown) * 8);
			if (shown <= 0.01f) continue;

			Theme.shadow(g, x, y, w, h, 8, shown);
			Theme.card(g, x, y, w, h, 8, Theme.PANEL, Theme.PANEL_EDGE);
			Theme.roundRect(g, x + 6, y + 7, 3, h - 14, 1, n.accent());
			Theme.text(g, font, Theme.fit(font, n.title(), w - 22), x + 15, y + 6, Theme.TEXT);
			Theme.text(g, font, Theme.fit(font, n.body(), w - 22), x + 15, y + 17, Theme.TEXT_DIM);

			// time left bar
			float left = 1 - Theme.clamp(age / (float) LIFETIME);
			Theme.roundRect(g, x + 8, y + h - 3, Math.round((w - 16) * left), 1, 0, Theme.alpha(n.accent(), 0.6f));
			y += Math.round((h + 6) * shown);
			stackY = y;
		}
	}
}
