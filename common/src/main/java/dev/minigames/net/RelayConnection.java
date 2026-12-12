package dev.minigames.net;

import java.io.IOException;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.nio.charset.StandardCharsets;
import java.util.Queue;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import dev.minigames.MinigamesClient;

/**
 * Keeps one TCP connection to the relay open in the background and reconnects when it drops.
 * Incoming messages are queued and handled on the game thread by {@link #drain}.
 */
public final class RelayConnection {
	public enum Status { NOT_SET_UP, CONNECTING, ONLINE, OFFLINE }

	public interface Handler {
		void onConnected();

		void onMessage(JsonObject msg);

		void onDisconnected();
	}

	private static final int PROTOCOL_VERSION = 1;

	private final Queue<Runnable> inbox = new ConcurrentLinkedQueue<>();
	private final ScheduledExecutorService writer = Executors.newSingleThreadScheduledExecutor(r -> {
		Thread t = new Thread(r, "Minigames relay writer");
		t.setDaemon(true);
		return t;
	});

	private volatile Status status = Status.NOT_SET_UP;
	private volatile String lastError = "";
	private volatile Socket socket;
	private volatile OutputStream out;
	private volatile Thread thread;
	private volatile boolean running;

	private String host;
	private int port;
	private String key;
	private String name;
	private String uuid;

	public RelayConnection() {
		writer.scheduleAtFixedRate(() -> {
			if (status == Status.ONLINE) {
				JsonObject ping = new JsonObject();
				ping.addProperty("t", "ping");
				writeNow(ping);
			}
		}, 20, 20, TimeUnit.SECONDS);
	}

	public Status status() {
		return status;
	}

	/** The relay's address, also used for the music player's audio downloads. */
	public synchronized String host() {
		return host;
	}

	public synchronized int port() {
		return port;
	}

	public String lastError() {
		return lastError;
	}

	/** (Re)starts the connection loop with new settings. */
	public synchronized void start(String host, int port, String key, String name, String uuid) {
		stop();
		this.host = host;
		this.port = port;
		this.key = key;
		this.name = name;
		this.uuid = uuid;
		if (host == null || host.isBlank()) {
			status = Status.NOT_SET_UP;
			return;
		}
		running = true;
		status = Status.CONNECTING;
		Thread t = new Thread(this::loop, "Minigames relay");
		t.setDaemon(true);
		thread = t;
		t.start();
	}

	public synchronized void stop() {
		running = false;
		Thread t = thread;
		thread = null;
		closeSocket();
		if (t != null) t.interrupt();
		if (status != Status.NOT_SET_UP) status = Status.OFFLINE;
	}

	public void send(JsonObject msg) {
		writer.execute(() -> writeNow(msg));
	}

	/** Sends and waits up to timeoutMs for it to be written, for a last message before the game closes. */
	public void sendNow(JsonObject msg, long timeoutMs) {
		try {
			writer.submit(() -> writeNow(msg)).get(timeoutMs, TimeUnit.MILLISECONDS);
		} catch (Exception ignored) {
			// not written in time: the seconds are already counted locally
		}
	}

	/** Runs queued network events. Call on the game thread every tick. */
	public void drain() {
		Runnable r;
		while ((r = inbox.poll()) != null) {
			try {
				r.run();
			} catch (Exception e) {
				MinigamesClient.LOGGER.error("Minigames: error handling relay message", e);
			}
		}
	}

	private void loop() {
		long backoff = 2000;
		while (running) {
			status = Status.CONNECTING;
			boolean welcomed = false;
			try (Socket s = new Socket()) {
				MinigamesClient.LOGGER.info("Minigames: connecting to relay {}:{}", host, port);
				s.connect(new InetSocketAddress(host, port), 8000);
				MinigamesClient.LOGGER.info("Minigames: TCP connected to {}:{}, sending hello", host, port);
				s.setTcpNoDelay(true);
				s.setSoTimeout(60_000);
				socket = s;
				out = s.getOutputStream();

				JsonObject hello = new JsonObject();
				hello.addProperty("t", "hello");
				hello.addProperty("ver", PROTOCOL_VERSION);
				hello.addProperty("name", name);
				hello.addProperty("uuid", uuid);
				hello.addProperty("key", key);
				writeNow(hello);

				LineReader in = new LineReader(s.getInputStream());
				String line;
				while (running && (line = in.readLine()) != null) {
					if (line.isBlank()) continue;
					JsonObject msg;
					try {
						msg = JsonParser.parseString(line).getAsJsonObject();
					} catch (Exception e) {
						continue;
					}
					String type = msg.has("t") ? msg.get("t").getAsString() : "";
					if (type.equals("welcome")) {
						welcomed = true;
						backoff = 2000;
						status = Status.ONLINE;
						lastError = "";
						MinigamesClient.LOGGER.info("Minigames: relay accepted us, online");
						// the handler sees welcome too (it says whether GIFs are on)
						inbox.add(() -> {
							handler().onConnected();
							handler().onMessage(msg);
						});
						continue;
					}
					if (type.equals("error") && msg.has("fatal") && msg.get("fatal").getAsBoolean()) {
						lastError = msg.has("msg") ? msg.get("msg").getAsString() : "Relay refused the connection";
					}
					inbox.add(() -> handler().onMessage(msg));
				}
				if (running && lastError.isEmpty()) lastError = "Relay closed the connection";
				if (running) MinigamesClient.LOGGER.warn("Minigames: relay connection ended: {}", lastError);
			} catch (SocketTimeoutException e) {
				lastError = "Relay stopped responding";
				MinigamesClient.LOGGER.warn("Minigames: relay {}:{} timed out", host, port);
			} catch (IOException e) {
				if (running) {
					lastError = "Can't reach " + host + ":" + port;
					MinigamesClient.LOGGER.warn("Minigames: can't reach relay {}:{}: {}", host, port, e.toString());
				}
			} finally {
				socket = null;
				out = null;
			}
			if (welcomed) inbox.add(() -> handler().onDisconnected());
			if (!running) break;
			status = Status.OFFLINE;
			try {
				Thread.sleep(backoff);
			} catch (InterruptedException e) {
				break;
			}
			backoff = Math.min(backoff * 2, 30_000);
		}
	}

	/**
	 * Reads newline-separated UTF-8 lines of up to MAX_LINE bytes (chat history with GIFs can be
	 * tens of KB on one line). A longer line is skipped rather than kept in memory.
	 */
	static final class LineReader {
		static final int MAX_LINE = 4 * 1024 * 1024;
		private final InputStream in;
		private final byte[] buf = new byte[64 * 1024];
		private int pos, end;
		private final ByteArrayOutputStream line = new ByteArrayOutputStream(8 * 1024);

		LineReader(InputStream in) {
			this.in = in;
		}

		/** The next line without its line break, or null at the end of the stream. */
		String readLine() throws IOException {
			line.reset();
			boolean tooLong = false;
			while (true) {
				if (pos >= end) {
					end = in.read(buf);
					pos = 0;
					if (end <= 0) {
						end = 0;
						return line.size() > 0 && !tooLong ? decode() : null;
					}
				}
				int start = pos;
				while (pos < end && buf[pos] != '\n') pos++;
				if (!tooLong) {
					if (line.size() + (pos - start) > MAX_LINE) {
						tooLong = true;
						line.reset();
					} else {
						line.write(buf, start, pos - start);
					}
				}
				if (pos < end) {
					pos++; // the '\n'
					if (tooLong) {
						MinigamesClient.LOGGER.warn("Minigames: skipped a relay message over {} bytes", MAX_LINE);
						tooLong = false;
						line.reset();
						continue;
					}
					return decode();
				}
			}
		}

		private String decode() {
			int n = line.size();
			byte[] b = line.toByteArray();
			if (n > 0 && b[n - 1] == '\r') n--;
			return new String(b, 0, n, StandardCharsets.UTF_8);
		}
	}

	private Handler handler() {
		return MinigamesClient.state();
	}

	private void writeNow(JsonObject msg) {
		OutputStream o = out;
		if (o == null) return;
		try {
			o.write((msg.toString() + "\n").getBytes(StandardCharsets.UTF_8));
			o.flush();
		} catch (IOException e) {
			closeSocket();
		}
	}

	private void closeSocket() {
		Socket s = socket;
		if (s != null) {
			try {
				s.close();
			} catch (IOException ignored) {
			}
		}
	}
}
