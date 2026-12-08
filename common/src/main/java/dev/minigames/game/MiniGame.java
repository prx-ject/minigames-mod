package dev.minigames.game;

import java.util.function.Function;

import net.minecraft.client.gui.screens.Screen;

/**
 * Describes one mini game. To add a new game, create a {@link GameSession} subclass for its
 * rules, a screen for it, and register it in {@link Games}. The relay needs no changes.
 *
 * @param id          short id sent over the network, lower case letters, digits and underscores
 * @param name        name shown in the menu
 * @param tagline     one short line shown under the name
 * @param accent      ARGB accent color for the game's card
 * @param sessions    makes the session (rules and state) when a match starts
 * @param screens     makes the screen that shows a session
 */
public record MiniGame(
		String id,
		String name,
		String tagline,
		int accent,
		Function<GameSession.Info, GameSession> sessions,
		Function<GameSession, Screen> screens) {
}
