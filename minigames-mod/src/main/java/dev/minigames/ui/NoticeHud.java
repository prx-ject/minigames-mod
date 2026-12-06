package dev.minigames.ui;

import java.util.List;

import dev.minigames.MinigamesClient;
import dev.minigames.MinigamesState;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;

/** Small pop-ups in the top right corner for invites and moves. */
public final class NoticeHud {
	private static final int LIFETIME = 7000;

	private NoticeHud() {
	}

	public static void render(GuiGraphicsExtractor g, DeltaTracker delta) {
		List<MinigamesState.Notice> notices = MinigamesClient.state().notices();
		if (notices.isEmpty()) return;
		Minecraft mc = Minecraft.getInstance();
		Font font = mc.font;
		int screenW = g.guiWidth();
		long now = MinigamesClient.now();

		int y = Overlay.noticeTop();
		for (int i = notices.size() - 1; i >= 0; i--) {
			MinigamesState.Notice n = notices.get(i);
			long age = now - n.createdAt();
			float in = Theme.easeOut(age / 260f);
			float out = Theme.easeOut((age - (LIFETIME - 300)) / 300f);
			float shown = in * (1 - out);

			int w = Math.max(font.width(n.title()), font.width(n.body())) + 30;
			w = Math.min(w, screenW - 16);
			int h = 30;
			int x = screenW - 8 - Math.round(w * shown) + Math.round((1 - shown) * 8);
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
		}
	}
}
