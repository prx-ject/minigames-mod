package dev.minigames.schem;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;

import dev.minigames.MinigamesClient;
import dev.minigames.Sounds;
import dev.minigames.mc.Mc;
import dev.minigames.net.RelayConnection;

/**
 * Sharing Litematica schematics through the relay. Sharing: we send schem_share (file size, checksum and the
 * placement), the relay answers with an upload token, and a background thread PUTs the file to
 * /schem/&lt;token&gt; on the relay's port. Receiving: the relay sends schem_offer (now, or when we join); Load
 * downloads /schem/&lt;id&gt;.litematic into Litematica's schematics folder (shared/&lt;sender&gt;/) and places it
 * where the sender has it, with the same rotation, mirror and sub-regions. Game thread only, apart from the
 * transfer threads, which hand their results back with {@link MinigamesClient#onGameThread}.
 */
public final class SchemShare {
	public static final int MAX_BYTES = 10 * 1024 * 1024;

	/** A schematic someone shared with us. */
	public record Offer(String id, String from, String name, int size, String sha, JsonObject placement, String dim, String world, long at) {
		/** Where it was shared from, if that isn't where we are now ("" when it matches or isn't known). */
		public String elsewhere() {
			String here = Mc.worldLabel(), dimHere = Mc.dimension();
			if (!world.isEmpty() && !here.isEmpty() && !world.equalsIgnoreCase(here)) return "Shared on " + world;
			if (!dim.isEmpty() && !dimHere.isEmpty() && !dim.equals(dimHere)) return "Shared in " + dimName(dim);
			return "";
		}

		public String coords() {
			try {
				JsonArray o = placement.getAsJsonArray("origin");
				return o.get(0).getAsInt() + ", " + o.get(1).getAsInt() + ", " + o.get(2).getAsInt();
			} catch (RuntimeException e) {
				return "";
			}
		}
	}

	private final List<Offer> offers = new ArrayList<>();
	/** offer id -> what's happening with it ("Downloading...", or an error). */
	private final Map<String, String> offerStatus = new HashMap<>();
	private String status = "";
	private boolean statusBad;
	private boolean sending;
	private long sendingSince;
	private int seq;
	/** What we're about to upload once the relay hands out a token. */
	private Pending pending;

	private record Pending(int seq, String name, byte[] data) {
	}

	private static boolean online() {
		return MinigamesClient.connection().status() == RelayConnection.Status.ONLINE;
	}

	public List<Offer> offers() {
		return offers;
	}

	public String offerStatus(String id) {
		return offerStatus.getOrDefault(id, "");
	}

	public String status() {
		if (sending && MinigamesClient.now() - sendingSince > 8000 && pending != null) {
			sending = false;
			pending = null;
			setStatus("No answer: the relay needs the new server.js", true);
		}
		return status;
	}

	public boolean statusBad() {
		return statusBad;
	}

	public boolean sending() {
		return sending;
	}

	private void setStatus(String text, boolean bad) {
		status = text;
		statusBad = bad;
	}

	/** Shares a placement with these players, or with everyone online when to is null. */
	public void share(LitematicaBridge.Placement p, List<String> to) {
		if (sending) return;
		if (!online()) {
			setStatus("Connect to the relay first", true);
			return;
		}
		JsonObject placement = LitematicaBridge.shareJson(p);
		if (placement == null) {
			setStatus("Litematica couldn't describe that placement", true);
			return;
		}
		Path file = p.file();
		String name = file.getFileName().toString();
		String dim = Mc.dimension(), world = Mc.worldLabel();
		int mySeq = ++seq;
		sending = true;
		sendingSince = MinigamesClient.now();
		setStatus("Reading " + name + "...", false);
		Thread t = new Thread(() -> {
			byte[] data;
			String sha;
			try {
				long size = Files.size(file);
				if (size > MAX_BYTES) throw new IOException("too big");
				data = Files.readAllBytes(file);
				sha = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(data));
			} catch (IOException | java.security.NoSuchAlgorithmException | RuntimeException e) {
				String why = e instanceof IOException && "too big".equals(e.getMessage())
						? "That schematic is over " + MAX_BYTES / 1024 / 1024 + " MB"
						: "Couldn't read " + name;
				MinigamesClient.onGameThread(() -> {
					sending = false;
					setStatus(why, true);
				});
				return;
			}
			MinigamesClient.onGameThread(() -> {
				if (!sending || seq != mySeq) return;
				pending = new Pending(mySeq, name, data);
				sendingSince = MinigamesClient.now();
				JsonObject m = new JsonObject();
				m.addProperty("t", "schem_share");
				m.addProperty("seq", mySeq);
				m.addProperty("name", name);
				m.addProperty("size", data.length);
				m.addProperty("sha", sha);
				m.add("placement", placement);
				m.addProperty("dim", dim);
				m.addProperty("world", world);
				if (to == null) {
					m.addProperty("to", "all");
				} else {
					JsonArray a = new JsonArray();
					for (String n : to) a.add(n);
					m.add("to", a);
				}
				MinigamesClient.connection().send(m);
				setStatus("Sharing " + name + "...", false);
			});
		}, "Minigames schematic read");
		t.setDaemon(true);
		t.start();
	}

	/** The relay is ready for the file. */
	public void onUpload(JsonObject msg) {
		Pending p = pending;
		if (p == null || msg.has("seq") && msg.get("seq").getAsInt() != p.seq()) return;
		pending = null;
		String token = str(msg, "token");
		String url = baseUrl();
		if (url == null || !token.matches("[0-9a-f]{24}")) {
			sending = false;
			setStatus("The relay didn't take the upload", true);
			return;
		}
		setStatus("Uploading " + p.name() + "...", false);
		Thread t = new Thread(() -> {
			String err = null;
			try {
				byte[] body = Base64.getEncoder().encode(p.data());
				HttpURLConnection c = (HttpURLConnection) URI.create(url + "/schem/" + token).toURL().openConnection();
				c.setRequestMethod("PUT");
				c.setDoOutput(true);
				c.setConnectTimeout(10_000);
				c.setReadTimeout(120_000);
				c.setFixedLengthStreamingMode(body.length);
				c.setRequestProperty("Content-Type", "text/plain");
				try (OutputStream out = c.getOutputStream()) {
					out.write(body);
				}
				int code = c.getResponseCode();
				if (code != 200) err = "Upload failed: " + readAll(code >= 400 ? c.getErrorStream() : c.getInputStream(), 200);
				c.disconnect();
			} catch (IOException | RuntimeException e) {
				err = "Upload failed: " + e.getMessage();
			}
			String fail = err;
			MinigamesClient.onGameThread(() -> {
				if (fail != null) {
					sending = false;
					setStatus(fail, true);
				}
				// on success the relay sends schem_sent
			});
		}, "Minigames schematic upload");
		t.setDaemon(true);
		t.start();
	}

	/** The relay stored it and offered it to everyone. */
	public void onSent(JsonObject msg) {
		sending = false;
		int n = msg.has("to") && msg.get("to").isJsonArray() ? msg.getAsJsonArray("to").size() : 0;
		int online = msg.has("online") ? msg.get("online").getAsInt() : 0;
		String text = "Shared " + str(msg, "name") + " with " + (n == 1 ? "1 player" : n + " players")
				+ (online < n ? " (" + online + " online now, the rest get it when they join)" : "");
		setStatus(text, false);
		MinigamesClient.state().notice("Schematic shared", text, 0xFF4FD1C5);
		Sounds.invite();
	}

	/** Someone shared a schematic with us. */
	public void onOffer(JsonObject msg) {
		try {
			String id = str(msg, "id");
			if (!id.matches("[0-9a-f]{24}")) return;
			for (Offer o : offers) if (o.id().equals(id)) return;
			JsonObject placement = msg.has("placement") && msg.get("placement").isJsonObject() ? msg.getAsJsonObject("placement") : new JsonObject();
			Offer o = new Offer(id, str(msg, "from"), str(msg, "name"), msg.has("size") ? msg.get("size").getAsInt() : 0, str(msg, "sha"),
					placement, str(msg, "dim"), str(msg, "world"), msg.has("at") ? msg.get("at").getAsLong() : 0);
			// a newer share of the same placement from the same player replaces the older one
			offers.removeIf(x -> x.from().equalsIgnoreCase(o.from()) && x.name().equals(o.name()));
			offers.add(0, o);
			while (offers.size() > 20) offers.remove(offers.size() - 1);
			String text = o.from() + " shared " + o.name();
			MinigamesClient.state().notice("Schematic shared with you", text, 0xFF4FD1C5);
			MinigamesClient.chat(text + (LitematicaBridge.available() ? ": type /gtschematics or press Schematics on the Play tab to load it"
					: " (install Litematica to load it)"));
			Sounds.invite();
		} catch (RuntimeException ignored) {
		}
	}

	/** Downloads an offer and places it in Litematica. */
	public void load(Offer o) {
		if (!LitematicaBridge.available()) {
			offerStatus.put(o.id(), "Install Litematica to load it");
			return;
		}
		if (offerStatus(o.id()).startsWith("Downloading")) return;
		if (!Mc.inWorld()) {
			offerStatus.put(o.id(), "Join a world first, then load it");
			return;
		}
		String url = baseUrl();
		Path base = LitematicaBridge.schematicsDir();
		if (url == null || base == null) {
			offerStatus.put(o.id(), url == null ? "Not connected to the relay" : "Litematica has no schematics folder");
			return;
		}
		Path dir = base.resolve("shared").resolve(safe(o.from()));
		String stem = o.name().replaceAll("(?i)\\.litematic$", "");
		Path file = dir.resolve(safe(stem) + "-" + (o.sha().length() >= 8 ? o.sha().substring(0, 8) : o.id().substring(0, 8)) + ".litematic");
		offerStatus.put(o.id(), "Downloading...");
		Thread t = new Thread(() -> {
			String err = null;
			try {
				if (!Files.isRegularFile(file)) {
					HttpURLConnection c = (HttpURLConnection) URI.create(url + "/schem/" + o.id() + ".litematic").toURL().openConnection();
					c.setConnectTimeout(10_000);
					c.setReadTimeout(60_000);
					int code = c.getResponseCode();
					if (code == 404) throw new IOException("it's no longer on the relay");
					if (code != 200) throw new IOException("the relay said " + code);
					byte[] data;
					try (InputStream in = c.getInputStream()) {
						data = readLimited(in, MAX_BYTES + 1);
					}
					if (data.length > MAX_BYTES) throw new IOException("it's too big");
					if (!o.sha().isEmpty()) {
						String sha = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(data));
						if (!sha.equalsIgnoreCase(o.sha())) throw new IOException("the download was damaged");
					}
					Files.createDirectories(dir);
					Path tmp = dir.resolve(file.getFileName() + ".part");
					Files.write(tmp, data);
					Files.move(tmp, file, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
				}
			} catch (IOException | java.security.NoSuchAlgorithmException | RuntimeException e) {
				err = "Couldn't download: " + e.getMessage();
			}
			String fail = err;
			MinigamesClient.onGameThread(() -> {
				if (fail != null) {
					offerStatus.put(o.id(), fail);
					return;
				}
				String placeErr = LitematicaBridge.place(file, o.placement(), stem);
				if (placeErr != null) {
					offerStatus.put(o.id(), placeErr);
					return;
				}
				offerStatus.remove(o.id());
				offers.remove(o);
				done(o.id());
				MinigamesClient.chat("Loaded " + o.name() + " from " + o.from() + " into Litematica");
				MinigamesClient.state().notice("Schematic loaded", o.name() + " from " + o.from(), 0xFF3DDC97);
			});
		}, "Minigames schematic download");
		t.setDaemon(true);
		t.start();
	}

	/** Not interested: the relay stops offering it. */
	public void dismiss(Offer o) {
		offers.remove(o);
		offerStatus.remove(o.id());
		done(o.id());
	}

	private void done(String id) {
		if (!online()) return;
		JsonObject m = new JsonObject();
		m.addProperty("t", "schem_done");
		m.addProperty("id", id);
		MinigamesClient.connection().send(m);
	}

	public void onError() {
		if (sending && pending != null) {
			sending = false;
			pending = null;
		}
	}

	public void onDisconnected() {
		sending = false;
		pending = null;
	}

	/** Shows a status line (the CI screenshot check uses it too). */
	public void showStatus(String text, boolean bad) {
		setStatus(text, bad);
	}

	/** Adds an offer as if the relay sent it (CI screenshot check). */
	public void addOfferForPreview(JsonObject msg) {
		onOffer(msg);
	}

	private static String baseUrl() {
		String host = MinigamesClient.connection().host();
		int port = MinigamesClient.connection().port();
		if (host == null || host.isBlank()) return null;
		String h = host.contains(":") && !host.startsWith("[") ? "[" + host + "]" : host; // IPv6
		return "http://" + h + ":" + port;
	}

	/** A file or folder name that's safe everywhere. */
	static String safe(String s) {
		String out = s == null ? "" : s.replaceAll("[^A-Za-z0-9 _\\-.()]", "_").replaceAll("^[.\\s]+", "").trim();
		if (out.length() > 48) out = out.substring(0, 48);
		return out.isEmpty() ? "schematic" : out;
	}

	static String dimName(String id) {
		return switch (id) {
			case "minecraft:overworld" -> "the Overworld";
			case "minecraft:the_nether" -> "the Nether";
			case "minecraft:the_end" -> "the End";
			default -> id;
		};
	}

	private static byte[] readLimited(InputStream in, int max) throws IOException {
		ByteArrayOutputStream out = new ByteArrayOutputStream();
		byte[] buf = new byte[65536];
		int n;
		while ((n = in.read(buf)) > 0) {
			out.write(buf, 0, n);
			if (out.size() > max) break;
		}
		return out.toByteArray();
	}

	private static String readAll(InputStream in, int max) {
		if (in == null) return "no answer";
		try (in) {
			return new String(readLimited(in, max), StandardCharsets.UTF_8).trim();
		} catch (IOException e) {
			return e.getMessage();
		}
	}

	private static String str(JsonObject o, String key) {
		try {
			return o.has(key) && o.get(key).isJsonPrimitive() ? o.get(key).getAsString() : "";
		} catch (RuntimeException e) {
			return "";
		}
	}
}
