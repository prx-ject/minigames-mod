package dev.minigames.ui;

import dev.minigames.MinigamesClient;
import dev.minigames.game.GameSession;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.input.KeyEvent;

/** Base for a screen that shows one match, with the pieces every game screen shares. */
public abstract class GameScreenBase extends UiScreen {
	protected final GameSession session;

	protected GameScreenBase(GameSession session) {
		super(session.game().name());
		this.session = session;
	}

	public GameSession session() {
		return session;
	}

	/** Leave button: quits a running match, or just closes a finished one. */
	protected void leaveMatch() {
		if (session.isEnded()) MinigamesClient.state().forget(session);
		else MinigamesClient.state().leave(session);
		minecraft.gui.setScreen(new MenuScreen());
	}

	@Override
	public void onClose() {
		// Closing with Esc keeps the match running; it stays in the menu under "Your matches".
		if (session.isEnded()) MinigamesClient.state().forget(session);
		super.onClose();
	}

	/** True while something on screen shouldn't be cut off by minimizing after a move (an animation, say). */
	protected boolean holdOpen() {
		return false;
	}

	boolean canAutoMinimize() {
		return !holdOpen();
	}

	@Override
	public void removed() {
		super.removed();
		// "Pin the game over the world": a closed match stays on the HUD
		Overlay.onGameScreenRemoved(this);
	}

	@Override
	public boolean keyPressed(KeyEvent event) {
		// the focus key puts the match back into its pinned view
		if (Overlay.enabled() && !isTyping() && MinigamesClient.focusKey() != null && MinigamesClient.focusKey().matches(event)) {
			onClose();
			return true;
		}
		return super.keyPressed(event);
	}

	/** Title on the left and a Leave/Close button on the right. */
	protected void header(GuiGraphicsExtractor g, String title, int px, int py, int pw) {
		Theme.textScaled(g, font, title, px + 16, py + 14, 1.35f, Theme.TEXT);
		button(g, "leave", session.isEnded() ? "Close" : "Leave", px + pw - 16 - 50, py + 12, 50, 16, UiScreen.Style.DANGER, true,
				this::leaveMatch);
	}

	/** Rounded name chip. Leaves room on the left (centre x+12, y+11) for the caller's icon. */
	protected void chip(GuiGraphicsExtractor g, int x, int y, int w, String name) {
		Theme.card(g, x, y, w, 22, 11, Theme.SURFACE, Theme.SURFACE_EDGE);
		Theme.text(g, font, Theme.fit(font, name, w - 28), x + 22, y + 7, Theme.TEXT);
	}

	/** Status line under the board; pops in larger when a round has just ended. */
	protected void statusText(GuiGraphicsExtractor g, String status, int color, boolean pop, long since, int cx, int y, int maxW) {
		if (pop) {
			float s = 1f + 0.25f * Theme.easeOutBack((MinigamesClient.now() - since) / 400f);
			String fitted = Theme.fit(font, status, Math.round(maxW / s));
			int w = Math.round(font.width(fitted) * s);
			Theme.textScaled(g, font, fitted, cx - w / 2f, y, s, color);
		} else {
			Theme.textCentered(g, font, Theme.fit(font, status, maxW), cx, y, color);
		}
	}

	/** Rematch / Accept rematch / Waiting button, with a hint when the opponent asked first. */
	protected void rematchButton(GuiGraphicsExtractor g, int cx, int by, int maxW, boolean iWant, boolean theyWant, Runnable request) {
		String label;
		UiScreen.Style style;
		if (iWant) {
			label = "Waiting for " + session.opponent();
			style = UiScreen.Style.SECONDARY;
		} else if (theyWant) {
			label = "Accept rematch";
			style = UiScreen.Style.SUCCESS;
		} else {
			label = "Rematch";
			style = UiScreen.Style.PRIMARY;
		}
		int w = Math.min(maxW, Math.max(100, font.width(label) + 24));
		button(g, "rematch", Theme.fit(font, label, w - 12), cx - w / 2, by, w, 20, style, !iWant, request);
		if (theyWant && !iWant) Theme.textCentered(g, font, session.opponent() + " wants a rematch", cx, by - 12, Theme.TEXT_DIM);
	}

	/** Shown once the match has ended for good (someone left or disconnected). */
	protected void backToMenuButton(GuiGraphicsExtractor g, int cx, int by) {
		button(g, "menu", "Back to menu", cx - 50, by, 100, 20, UiScreen.Style.SECONDARY, true, () -> {
			MinigamesClient.state().forget(session);
			minecraft.gui.setScreen(new MenuScreen());
		});
	}

	/** Sliding underline that shows whose turn it is (0 = left chip, 1 = right chip). */
	protected float slideBar(GuiGraphicsExtractor g, float current, float target, int leftX, int rightX, int y, int chipW, int color) {
		if (current < 0) current = target;
		current = Theme.approach(current, target, dt, 14f);
		int barX = Math.round(leftX + (rightX - leftX) * current);
		Theme.roundRect(g, barX + 10, y, chipW - 20, 2, 1, color);
		return current;
	}
}
