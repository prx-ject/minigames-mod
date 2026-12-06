package dev.minigames;

import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.stream.Stream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import net.fabricmc.loader.api.FabricLoader;
import net.fabricmc.loader.api.ModContainer;
import net.fabricmc.loader.api.metadata.ModOrigin;
import net.minecraft.client.Minecraft;

/**
 * Checks GitHub for a newer release at launch and, if there is one, downloads it next to the
 * current jar as "minigames-x.y.z.jar.pending" (Fabric ignores that name). A running game can't
 * replace its own jar on Windows, so when Minecraft closes, a small helper process waits for it to
 * exit, deletes the old jar and renames the new one into place. Errors are logged and ignored.
 */
public final class Updater {
	public static final String REPO = "prx-ject/minigames-mod";
	private static final String API = "https://api.github.com/repos/" + REPO + "/releases/latest";
	private static final String PENDING = ".pending";

	private static volatile String status = "Not checked yet";
	private static final AtomicBoolean running = new AtomicBoolean();
	private static final AtomicBoolean hookAdded = new AtomicBoolean();
	/** The downloaded update waiting to be installed, and the jar it replaces. */
	private static volatile Path pending, oldJar;
	private static volatile String pendingVersion;

	private Updater() {
	}

	public static String status() {
		return status;
	}

	public static String currentVersion() {
		return container().map(c -> c.getMetadata().getVersion().getFriendlyString()).orElse("?");
	}

	private static Optional<ModContainer> container() {
		return FabricLoader.getInstance().getModContainer(MinigamesClient.MOD_ID);
	}

	/** The jar we were loaded from, or null in a dev environment / unusual setup. */
	private static Path ownJar() {
		if (FabricLoader.getInstance().isDevelopmentEnvironment()) return null;
		ModContainer c = container().orElse(null);
		if (c == null) return null;
		ModOrigin origin = c.getOrigin();
		if (origin.getKind() != ModOrigin.Kind.PATH) return null;
		for (Path p : origin.getPaths()) {
			if (Files.isRegularFile(p) && p.getFileName().toString().toLowerCase(Locale.ROOT).endsWith(".jar")) return p;
		}
		return null;
	}

	/** Called once the game has started: tidies old downloads, then checks if enabled. */
	public static void onStarted() {
		Path jar = ownJar();
		if (jar == null) {
			status = "Dev build, no updates";
			return;
		}
		Thread t = new Thread(() -> {
			try {
				tidyPending(jar);
			} catch (Exception e) {
				MinigamesClient.LOGGER.warn("Minigames updater: couldn't tidy old downloads", e);
			}
			MinigamesConfig cfg = MinigamesClient.config();
			if (pending == null && cfg != null && cfg.checkUpdates) runCheck(jar);
			else if (pending == null && cfg != null && !cfg.checkUpdates) status = "Not checking at launch";
		}, "Minigames updater");
		t.setDaemon(true);
		t.start();
	}

	/** "Check now" in Settings. */
	public static void checkNow() {
		Path jar = ownJar();
		if (jar == null) {
			status = "Dev build, no updates";
			return;
		}
		if (pending != null) return; // already downloaded, just needs a restart
		Thread t = new Thread(() -> runCheck(jar), "Minigames updater");
		t.setDaemon(true);
		t.start();
	}

	private static void runCheck(Path jar) {
		if (!running.compareAndSet(false, true)) return;
		try {
			status = "Checking...";
			check(jar);
		} catch (Exception e) {
			status = "Couldn't check";
			MinigamesClient.LOGGER.warn("Minigames updater: update check failed ({})", e.toString());
		} finally {
			running.set(false);
		}
	}

	private static void check(Path jar) throws Exception {
		HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).followRedirects(HttpClient.Redirect.NORMAL).build();
		HttpRequest req = HttpRequest.newBuilder(URI.create(API)).timeout(Duration.ofSeconds(10))
				.header("User-Agent", "minigames-mod-updater").header("Accept", "application/vnd.github+json").GET().build();
		HttpResponse<String> res = http.send(req, HttpResponse.BodyHandlers.ofString());
		if (res.statusCode() == 404) {
			status = "No releases yet";
			return;
		}
		if (res.statusCode() != 200) throw new IOException("GitHub answered " + res.statusCode());
		JsonObject rel = JsonParser.parseString(res.body()).getAsJsonObject();
		if (bool(rel, "draft") || bool(rel, "prerelease")) {
			status = "Up to date";
			return;
		}
		String latest = str(rel, "tag_name").replaceFirst("^[vV]", "");
		String current = currentVersion();
		if (compare(latest, current) <= 0) {
			status = "Up to date";
			return;
		}

		JsonObject asset = null;
		JsonElement assets = rel.get("assets");
		if (assets != null && assets.isJsonArray()) {
			for (JsonElement e : (JsonArray) assets) {
				JsonObject a = e.getAsJsonObject();
				String name = str(a, "name");
				if (name.startsWith("minigames-") && name.endsWith(".jar") && !name.contains("sources")) {
					asset = a;
					break;
				}
			}
		}
		if (asset == null) throw new IOException("release " + latest + " has no minigames jar");
		String name = str(asset, "name");
		if (name.contains("/") || name.contains("\\") || name.contains("..")) throw new IOException("odd asset name " + name);

		status = "Downloading " + latest + "...";
		Path dir = jar.getParent();
		Path part = dir.resolve(name + ".part");
		Path target = dir.resolve(name + PENDING);
		HttpRequest dl = HttpRequest.newBuilder(URI.create(str(asset, "browser_download_url"))).timeout(Duration.ofSeconds(60))
				.header("User-Agent", "minigames-mod-updater").header("Accept", "application/octet-stream").GET().build();
		HttpResponse<Path> got = http.send(dl, HttpResponse.BodyHandlers.ofFile(part));
		if (got.statusCode() != 200) {
			Files.deleteIfExists(part);
			throw new IOException("download answered " + got.statusCode());
		}
		String digest = str(asset, "digest");
		if (digest.startsWith("sha256:")) {
			String want = digest.substring(7).toLowerCase(Locale.ROOT);
			String have = sha256(part);
			if (!want.equals(have)) {
				Files.deleteIfExists(part);
				throw new IOException("download checksum didn't match");
			}
		}
		String inside = jarVersion(part);
		if (inside == null || compare(inside, latest) != 0) {
			Files.deleteIfExists(part);
			throw new IOException("downloaded jar isn't Minigames " + latest);
		}
		Files.move(part, target, StandardCopyOption.REPLACE_EXISTING);
		ready(jar, target, latest, true);
	}

	/** Deletes old .pending files and picks up a newer one whose install didn't happen. */
	private static void tidyPending(Path jar) throws IOException {
		String current = currentVersion();
		Path best = null;
		String bestVersion = null;
		try (Stream<Path> files = Files.list(jar.getParent())) {
			for (Path p : (Iterable<Path>) files::iterator) {
				String n = p.getFileName().toString();
				if (n.endsWith(".jar.part") && n.startsWith("minigames-")) {
					Files.deleteIfExists(p);
					continue;
				}
				if (!n.startsWith("minigames-") || !n.endsWith(".jar" + PENDING)) continue;
				String v = jarVersion(p);
				if (v == null || compare(v, current) <= 0) {
					Files.deleteIfExists(p); // broken, or not newer than what's running
				} else if (bestVersion == null || compare(v, bestVersion) > 0) {
					if (best != null) Files.deleteIfExists(best);
					best = p;
					bestVersion = v;
				} else {
					Files.deleteIfExists(p);
				}
			}
		}
		if (best != null) ready(jar, best, bestVersion, true);
	}

	private static void ready(Path jar, Path file, String version, boolean announce) {
		oldJar = jar;
		pending = file;
		pendingVersion = version;
		status = "Downloaded " + version + ", restart to install";
		if (hookAdded.compareAndSet(false, true)) {
			Runtime.getRuntime().addShutdownHook(new Thread(Updater::scheduleSwap, "Minigames update install"));
		}
		if (announce) {
			String text = "Minigames " + version + " downloaded. It installs when you close Minecraft.";
			MinigamesClient.LOGGER.info("Minigames updater: {}", text);
			Minecraft.getInstance().execute(() -> {
				MinigamesClient.state().notice("Update downloaded", "Minigames " + version + " installs when you close Minecraft", 0xFF3DDC97);
				MinigamesClient.chat(text);
			});
		}
	}

	/** At JVM exit: start a helper that swaps the jars once this process is gone. */
	private static void scheduleSwap() {
		Path from = pending, old = oldJar;
		if (from == null || old == null || !Files.exists(from)) return;
		String finalName = from.getFileName().toString();
		finalName = finalName.substring(0, finalName.length() - PENDING.length());
		long pid = ProcessHandle.current().pid();
		try {
			ProcessBuilder pb;
			if (System.getProperty("os.name", "").toLowerCase(Locale.ROOT).contains("win")) {
				String script = "Wait-Process -Id " + pid + " -ErrorAction SilentlyContinue; Start-Sleep -Milliseconds 500; "
						+ "Remove-Item -LiteralPath " + psQuote(old.toString()) + " -Force; "
						+ "Rename-Item -LiteralPath " + psQuote(from.toString()) + " -NewName " + psQuote(finalName);
				String encoded = java.util.Base64.getEncoder().encodeToString(script.getBytes(StandardCharsets.UTF_16LE));
				pb = new ProcessBuilder("powershell", "-NoProfile", "-NonInteractive", "-WindowStyle", "Hidden", "-EncodedCommand", encoded);
			} else {
				String script = "while kill -0 " + pid + " 2>/dev/null; do sleep 0.5; done; rm -f " + shQuote(old.toString()) + "; mv "
						+ shQuote(from.toString()) + " " + shQuote(from.resolveSibling(finalName).toString());
				pb = new ProcessBuilder("sh", "-c", script);
			}
			pb.redirectErrorStream(true).redirectOutput(ProcessBuilder.Redirect.DISCARD);
			pb.start();
		} catch (Exception e) {
			// the .pending file stays; the next launch tries again
			System.err.println("[Minigames] couldn't schedule the update install: " + e);
		}
	}

	private static String psQuote(String s) {
		return "'" + s.replace("'", "''") + "'";
	}

	private static String shQuote(String s) {
		return "'" + s.replace("'", "'\\''") + "'";
	}

	/** The version inside a Minigames jar, or null if it isn't one. */
	private static String jarVersion(Path file) {
		try (ZipFile zip = new ZipFile(file.toFile())) {
			ZipEntry e = zip.getEntry("fabric.mod.json");
			if (e == null) return null;
			try (InputStream in = zip.getInputStream(e)) {
				JsonObject o = JsonParser.parseReader(new InputStreamReader(in, StandardCharsets.UTF_8)).getAsJsonObject();
				if (!MinigamesClient.MOD_ID.equals(str(o, "id"))) return null;
				String v = str(o, "version");
				return v.isEmpty() ? null : v;
			}
		} catch (Exception e) {
			return null;
		}
	}

	private static String sha256(Path file) throws Exception {
		MessageDigest md = MessageDigest.getInstance("SHA-256");
		try (InputStream in = Files.newInputStream(file)) {
			byte[] buf = new byte[65536];
			int n;
			while ((n = in.read(buf)) > 0) md.update(buf, 0, n);
		}
		return HexFormat.of().formatHex(md.digest());
	}

	/** Compares dotted versions number by number (1.10.0 > 1.9.4); anything after '-' or '+' is ignored. */
	static int compare(String a, String b) {
		List<Integer> x = parts(a), y = parts(b);
		for (int i = 0; i < Math.max(x.size(), y.size()); i++) {
			int p = i < x.size() ? x.get(i) : 0, q = i < y.size() ? y.get(i) : 0;
			if (p != q) return Integer.compare(p, q);
		}
		return 0;
	}

	private static List<Integer> parts(String v) {
		String core = v.split("[-+]", 2)[0];
		java.util.ArrayList<Integer> out = new java.util.ArrayList<>();
		for (String s : core.split("\\.")) {
			try {
				out.add(Integer.parseInt(s.replaceAll("\\D", "")));
			} catch (NumberFormatException e) {
				out.add(0);
			}
		}
		return out;
	}

	private static String str(JsonObject o, String key) {
		JsonElement e = o.get(key);
		return e == null || e.isJsonNull() ? "" : e.getAsString();
	}

	private static boolean bool(JsonObject o, String key) {
		JsonElement e = o.get(key);
		return e != null && !e.isJsonNull() && e.getAsBoolean();
	}

	public static String pendingVersion() {
		return pendingVersion;
	}
}
