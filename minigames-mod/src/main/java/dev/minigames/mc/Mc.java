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

	/** Which world this is, for telling apart shared schematics: the server address, or "singleplayer". */
	public static String worldLabel() {
		Minecraft mc = Minecraft.getInstance();
		if (mc.player == null) return "";
		net.minecraft.client.multiplayer.ServerData server = mc.getCurrentServer();
		if (server != null && server.ip != null && !server.ip.isBlank()) return server.ip.trim().toLowerCase(Locale.ROOT);
		return "singleplayer";
	}

	/** The dimension the player is in, like "minecraft:overworld" ("" outside a world). */
	public static String dimension() {
		Minecraft mc = Minecraft.getInstance();
		return mc.level == null ? "" : mc.level.dimension().identifier().toString();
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

	// ----- admin pranks -----

	/** Every sound id this game knows (vanilla plus any mods), sorted. */
	public static java.util.List<String> soundIds() {
		java.util.List<String> out = new java.util.ArrayList<>();
		for (net.minecraft.resources.Identifier id : Minecraft.getInstance().getSoundManager().getAvailableSounds()) out.add(id.toString());
		java.util.Collections.sort(out);
		return out;
	}

	/** Plays a sound by id: "in their head", or from a couple of blocks behind the player. */
	public static void playSoundId(String id, float pitch, boolean behind) {
		net.minecraft.resources.Identifier loc = net.minecraft.resources.Identifier.tryParse(id);
		if (loc == null) return;
		Minecraft mc = Minecraft.getInstance();
		net.minecraft.world.entity.player.Player p = mc.player;
		net.minecraft.util.RandomSource rnd = net.minecraft.client.resources.sounds.SoundInstance.createUnseededRandom();
		net.minecraft.client.resources.sounds.SoundInstance sound;
		if (behind && p != null) {
			net.minecraft.world.phys.Vec3 look = p.getLookAngle();
			double x = p.getX() - look.x * 2.5, y = p.getEyeY(), z = p.getZ() - look.z * 2.5;
			sound = new net.minecraft.client.resources.sounds.SimpleSoundInstance(loc, net.minecraft.sounds.SoundSource.MASTER, 1f, pitch, rnd, false, 0,
					net.minecraft.client.resources.sounds.SoundInstance.Attenuation.LINEAR, x, y, z, false);
		} else {
			sound = new net.minecraft.client.resources.sounds.SimpleSoundInstance(loc, net.minecraft.sounds.SoundSource.MASTER, 1f, pitch, rnd, false, 0,
					net.minecraft.client.resources.sounds.SoundInstance.Attenuation.NONE, 0, 0, 0, true);
		}
		mc.getSoundManager().play(sound);
	}

	public static int hotbarSlot() {
		Minecraft mc = Minecraft.getInstance();
		return mc.player == null ? 0 : mc.player.getInventory().getSelectedSlot();
	}

	public static void setHotbarSlot(int slot) {
		Minecraft mc = Minecraft.getInstance();
		if (mc.player != null) mc.player.getInventory().setSelectedSlot(slot);
	}

	/** Minecraft's Master Volume slider, 0..1 (the shared music follows it). */
	public static float masterVolume() {
		try {
			return Minecraft.getInstance().options.getSoundSourceVolume(net.minecraft.sounds.SoundSource.MASTER);
		} catch (RuntimeException e) {
			return 1f;
		}
	}

	public static int renderDistance() {
		return Minecraft.getInstance().options.renderDistance().get();
	}

	public static void setRenderDistance(int chunks) {
		Minecraft.getInstance().options.renderDistance().set(chunks);
	}

	public static int framerateLimit() {
		return Minecraft.getInstance().options.framerateLimit().get();
	}

	public static void setFramerateLimit(int fps) {
		Minecraft.getInstance().options.framerateLimit().set(fps);
	}

	public static void saveOptions() {
		Minecraft.getInstance().options.save();
	}

	/** The "Time out" prank: leaves the world and shows Minecraft's own "Connection Lost / Timed out" screen. */
	public static void fakeTimeout() {
		Minecraft mc = Minecraft.getInstance();
		if (mc.level == null) return;
		boolean local = mc.isLocalServer();
		net.minecraft.client.gui.screens.Screen back = local ? new net.minecraft.client.gui.screens.TitleScreen()
				: new net.minecraft.client.gui.screens.multiplayer.JoinMultiplayerScreen(new net.minecraft.client.gui.screens.TitleScreen());
		net.minecraft.client.gui.screens.Screen screen = new net.minecraft.client.gui.screens.DisconnectedScreen(back,
				Component.translatable("disconnect.lost"), Component.translatable("disconnect.timeout"));
		mc.level.disconnect(Component.translatable("disconnect.timeout"));
		mc.disconnect(screen, false);
	}
}
