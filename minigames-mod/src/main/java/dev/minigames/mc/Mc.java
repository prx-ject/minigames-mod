package dev.minigames.mc;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;

import dev.minigames.MinigamesClient;
import net.fabricmc.loader.api.FabricLoader;
import net.fabricmc.loader.api.ModContainer;
import net.fabricmc.loader.api.metadata.ModOrigin;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

/** The bits of Minecraft and the mod loader that differ between versions (this is the Fabric 26.3 one). */
public final class Mc {
	/** Release assets for this build start with this (the Forge build's start with "Minigames-Forge-"). */
	public static final String ASSET_PREFIX = "minigames-";
	/** Shown in Settings next to the version. */
	public static final String BUILD = "Fabric 26.3";

	private Mc() {
	}

	public static Screen screen() {
		return Minecraft.getInstance().gui.screen();
	}

	public static void setScreen(Screen screen) {
		Minecraft.getInstance().gui.setScreen(screen);
	}

	/** True while a loading overlay covers the game. */
	public static boolean hasOverlay() {
		return Minecraft.getInstance().gui.overlay() != null;
	}

	public static boolean inWorld() {
		return Minecraft.getInstance().player != null;
	}

	/** Adds a line to Minecraft's chat (only this player sees it). */
	public static void addChat(Component line) {
		Minecraft.getInstance().gui.hud.getChat().addClientSystemMessage(line);
	}

	public static String userName() {
		return Minecraft.getInstance().getUser().getName();
	}

	public static String profileId() {
		return String.valueOf(Minecraft.getInstance().getUser().getProfileId());
	}

	/** Draws another screen as a backdrop, with the mouse out of the way. */
	public static void renderScreen(Screen screen, Gfx g, float partialTick) {
		screen.extractRenderStateWithTooltipAndSubtitles(g.raw(), -10000, -10000, partialTick);
	}

	public static void resizeScreen(Screen screen, int w, int h) {
		screen.resize(w, h);
	}

	/** Grey text shown in an empty text box. */
	public static void setHint(EditBox box, String text) {
		box.setHint(Component.literal(text));
	}

	public static void cursorToEnd(EditBox box) {
		box.moveCursorToEnd(false);
	}

	public static Path configDir() {
		return FabricLoader.getInstance().getConfigDir();
	}

	public static String modVersion() {
		return FabricLoader.getInstance().getModContainer(MinigamesClient.MOD_ID)
				.map(c -> c.getMetadata().getVersion().getFriendlyString()).orElse("?");
	}

	/** The jar we were loaded from, or null in a dev environment / unusual setup. */
	public static Path modJar() {
		if (FabricLoader.getInstance().isDevelopmentEnvironment()) return null;
		ModContainer c = FabricLoader.getInstance().getModContainer(MinigamesClient.MOD_ID).orElse(null);
		if (c == null) return null;
		ModOrigin origin = c.getOrigin();
		if (origin.getKind() != ModOrigin.Kind.PATH) return null;
		for (Path p : origin.getPaths()) {
			if (Files.isRegularFile(p) && p.getFileName().toString().toLowerCase(Locale.ROOT).endsWith(".jar")) return p;
		}
		return null;
	}

	/** The CI screenshot check only takes screenshots on the Forge build so far. */
	public static void screenshot(String name) {
		MinigamesClient.LOGGER.info("Minigames: no screenshot support on this build ({})", name);
	}

	/** The CI screenshot check's throwaway world: not done on this build yet. */
	public static boolean openTestWorld() {
		return false;
	}

	/** The CI screenshot check's chat click: no test world on this build. */
	public static boolean clickChatItem() {
		return false;
	}

	/** CI screenshot check only: no test world on this build. */
	public static void runCommand(String command) {
	}

	public static void openChat() {
	}

	/** Closes Minecraft the normal way. */
	public static void quit() {
		Minecraft.getInstance().stop();
	}
}
