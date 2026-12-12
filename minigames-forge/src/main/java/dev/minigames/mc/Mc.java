package dev.minigames.mc;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;

import dev.minigames.MinigamesClient;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraftforge.fml.ModList;
import net.minecraftforge.fml.loading.FMLEnvironment;
import net.minecraftforge.fml.loading.FMLPaths;
import net.minecraftforge.forgespi.language.IModFileInfo;

/** The bits of Minecraft and the mod loader that differ between versions (this is the Forge 1.20.1 one). */
public final class Mc {
	/**
	 * Release assets for this build start with this. It must not start with "minigames-": that's
	 * what the Fabric 26.3 build (including copies already out there) looks for.
	 */
	public static final String ASSET_PREFIX = "Minigames-Forge-1.20.1-";
	/** Shown in Settings next to the version. */
	public static final String BUILD = "Forge 1.20.1";

	private Mc() {
	}

	public static Screen screen() {
		return Minecraft.getInstance().screen;
	}

	public static void setScreen(Screen screen) {
		Minecraft.getInstance().setScreen(screen);
	}

	/** True while a loading overlay covers the game. */
	public static boolean hasOverlay() {
		return Minecraft.getInstance().getOverlay() != null;
	}

	public static boolean inWorld() {
		return Minecraft.getInstance().player != null;
	}

	/** Adds a line to Minecraft's chat (only this player sees it). */
	public static void addChat(Component line) {
		Minecraft.getInstance().gui.getChat().addMessage(line);
	}

	public static String userName() {
		return Minecraft.getInstance().getUser().getName();
	}

	public static String profileId() {
		return String.valueOf(Minecraft.getInstance().getUser().getProfileId());
	}

	/** Draws another screen as a backdrop, with the mouse out of the way. */
	public static void renderScreen(Screen screen, Gfx g, float partialTick) {
		screen.render(g.raw(), -10000, -10000, partialTick);
	}

	public static void resizeScreen(Screen screen, int w, int h) {
		screen.resize(Minecraft.getInstance(), w, h);
	}

	/** Grey text shown in an empty text box. 1.20.1 doesn't clip it to the box, so it's cut to fit here. */
	public static void setHint(EditBox box, String text) {
		net.minecraft.client.gui.Font font = Minecraft.getInstance().font;
		int room = box.getInnerWidth();
		if (font.width(text) > room) text = font.plainSubstrByWidth(text, Math.max(0, room - font.width("..."))) + "...";
		box.setHint(Component.literal(text));
	}

	public static void cursorToEnd(EditBox box) {
		box.moveCursorToEnd();
	}

	public static Path configDir() {
		return FMLPaths.CONFIGDIR.get();
	}

	public static String modVersion() {
		return ModList.get().getModContainerById(MinigamesClient.MOD_ID)
				.map(c -> c.getModInfo().getVersion().toString()).orElse("?");
	}

	/** The jar we were loaded from, or null in a dev environment / unusual setup. */
	public static Path modJar() {
		if (!FMLEnvironment.production) return null;
		IModFileInfo info = ModList.get().getModFileById(MinigamesClient.MOD_ID);
		if (info == null) return null;
		Path p = info.getFile().getFilePath();
		if (p != null && Files.isRegularFile(p) && p.getFileName().toString().toLowerCase(Locale.ROOT).endsWith(".jar")) return p;
		return null;
	}

	/** Saves a screenshot of the last frame to screenshots/name.png (the CI screenshot check). */
	public static void screenshot(String name) {
		Minecraft mc = Minecraft.getInstance();
		net.minecraft.client.Screenshot.grab(mc.gameDirectory, name + ".png", mc.getMainRenderTarget(), msg -> {
		});
	}

	/** Makes and opens a throwaway creative world (the CI screenshot check only). */
	public static boolean openTestWorld() {
		Minecraft mc = Minecraft.getInstance();
		net.minecraft.world.level.LevelSettings settings = new net.minecraft.world.level.LevelSettings("minigames-smoke",
				net.minecraft.world.level.GameType.CREATIVE, false, net.minecraft.world.Difficulty.PEACEFUL, true,
				new net.minecraft.world.level.GameRules(), net.minecraft.world.level.WorldDataConfiguration.DEFAULT);
		net.minecraft.world.level.levelgen.WorldOptions options = new net.minecraft.world.level.levelgen.WorldOptions(42L, false, false);
		mc.createWorldOpenFlows().createFreshLevel("minigames-smoke", settings, options,
				net.minecraft.world.level.levelgen.presets.WorldPresets::createNormalWorldDimensions);
		return true;
	}

	/** Opens Minecraft's chat box. */
	/**
	 * The CI screenshot check: finds a showcased item's label in the open chat and clicks it the way
	 * the mouse does (through Forge's click event). Returns true if a label was found and clicked.
	 */
	public static boolean clickChatItem() {
		Minecraft mc = Minecraft.getInstance();
		if (mc.screen == null) return false;
		int h = mc.getWindow().getGuiScaledHeight();
		for (int y = h - 20; y > h - 220; y -= 2) {
			for (int x = 2; x < 330; x += 2) {
				net.minecraft.network.chat.Style st = mc.gui.getChat().getClickedComponentStyleAt(x, y);
				if (st == null || st.getInsertion() == null || !st.getInsertion().startsWith(dev.minigames.chat.ItemLinks.PREFIX)) continue;
				Screen s = mc.screen;
				if (!net.minecraftforge.common.MinecraftForge.EVENT_BUS.post(new net.minecraftforge.client.event.ScreenEvent.MouseButtonPressed.Pre(s, x, y, 0))) {
					s.mouseClicked(x, y, 0);
				}
				return mc.screen instanceof dev.minigames.ui.ItemPopupScreen;
			}
		}
		return false;
	}

	/** Runs a command the way typing it in chat does (client commands first). CI screenshot check only. */
	public static void runCommand(String command) {
		Minecraft mc = Minecraft.getInstance();
		if (mc.player != null) mc.player.connection.sendCommand(command);
	}

	public static void openChat() {
		Minecraft.getInstance().setScreen(new net.minecraft.client.gui.screens.ChatScreen(""));
	}

	/** Closes Minecraft the normal way. */
	public static void quit() {
		Minecraft.getInstance().stop();
	}

	// ----- admin pranks -----

	/** Every sound id this game knows (vanilla plus any mods), sorted. */
	public static java.util.List<String> soundIds() {
		java.util.List<String> out = new java.util.ArrayList<>();
		for (net.minecraft.resources.ResourceLocation id : Minecraft.getInstance().getSoundManager().getAvailableSounds()) out.add(id.toString());
		java.util.Collections.sort(out);
		return out;
	}

	/** Plays a sound by id: "in their head", or from a couple of blocks behind the player. */
	public static void playSoundId(String id, float pitch, boolean behind) {
		net.minecraft.resources.ResourceLocation loc = net.minecraft.resources.ResourceLocation.tryParse(id);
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
		return mc.player == null ? 0 : mc.player.getInventory().selected;
	}

	public static void setHotbarSlot(int slot) {
		Minecraft mc = Minecraft.getInstance();
		if (mc.player != null) mc.player.getInventory().selected = slot;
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
		mc.level.disconnect();
		mc.clearLevel();
		mc.setScreen(new net.minecraft.client.gui.screens.DisconnectedScreen(back, Component.translatable("disconnect.lost"),
				Component.translatable("disconnect.timeout")));
	}
}
