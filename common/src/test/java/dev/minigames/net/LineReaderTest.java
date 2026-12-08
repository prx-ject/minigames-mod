package dev.minigames.net;

import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;

/**
 * Headless check that the relay connection reads long lines whole (chat history with GIFs can be
 * hundreds of KB on one line), splits CRLF and LF, and keeps multi-byte UTF-8 intact across its
 * buffer. Run with {@code gradlew chatTest}.
 */
public final class LineReaderTest {
	private static int fails;

	private static void check(boolean ok, String what) {
		System.out.println((ok ? "PASS  " : "FAIL  ") + what);
		if (!ok) fails++;
	}

	/** Hands out at most 7 bytes per read, like a slow socket. */
	private static InputStream trickle(byte[] data) {
		return new ByteArrayInputStream(data) {
			@Override
			public synchronized int read(byte[] b, int off, int len) {
				return super.read(b, off, Math.min(len, 7));
			}
		};
	}

	public static void main(String[] args) throws Exception {
		StringBuilder big = new StringBuilder("{\"t\":\"chat_history\",\"messages\":\"");
		while (big.length() < 600_000) big.append("café 🔥 ");
		big.append("\"}");
		String text = "{\"t\":\"welcome\"}\r\n" + big + "\n{\"t\":\"chat\",\"text\":\"hi\"}";
		RelayConnection.LineReader r = new RelayConnection.LineReader(new ByteArrayInputStream(text.getBytes(StandardCharsets.UTF_8)));
		check("{\"t\":\"welcome\"}".equals(r.readLine()), "CRLF line read without the \\r");
		String line = r.readLine();
		check(line != null && line.equals(big.toString()), "a 600 KB line comes back whole (" + (line == null ? 0 : line.length()) + " chars)");
		check("{\"t\":\"chat\",\"text\":\"hi\"}".equals(r.readLine()), "last line without a newline is still returned");
		check(r.readLine() == null, "then end of stream");

		r = new RelayConnection.LineReader(trickle("é🔥x\nok\n".getBytes(StandardCharsets.UTF_8)));
		check("é🔥x".equals(r.readLine()) && "ok".equals(r.readLine()), "UTF-8 split across tiny reads decodes correctly");

		System.out.println(fails == 0 ? "All line reader checks passed" : fails + " line reader check(s) FAILED");
		if (fails > 0) System.exit(1);
	}
}
