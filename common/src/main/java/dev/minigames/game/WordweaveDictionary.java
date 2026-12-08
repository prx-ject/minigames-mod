package dev.minigames.game;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.zip.GZIPInputStream;

import dev.minigames.MinigamesClient;

/**
 * The Wordweave word list (ENABLE, public domain), loaded once in the background from
 * assets/minigames/wordweave/words.txt.gz.
 */
public final class WordweaveDictionary {
	private static final String RESOURCE = "/assets/minigames/wordweave/words.txt.gz";
	private static final String EXTRA = "/assets/minigames/wordweave/extra.txt";
	private static volatile CompletableFuture<Set<String>> words;

	private WordweaveDictionary() {
	}

	/** Starts loading in the background, if it hasn't started yet. */
	public static void preload() {
		future();
	}

	private static CompletableFuture<Set<String>> future() {
		CompletableFuture<Set<String>> f = words;
		if (f == null) {
			synchronized (WordweaveDictionary.class) {
				f = words;
				if (f == null) {
					f = CompletableFuture.supplyAsync(WordweaveDictionary::load);
					words = f;
				}
			}
		}
		return f;
	}

	private static Set<String> load() {
		Set<String> set = new HashSet<>(200_000);
		try (InputStream in = WordweaveDictionary.class.getResourceAsStream(RESOURCE)) {
			if (in == null) {
				MinigamesClient.LOGGER.error("Minigames: Wordweave word list {} is missing from the jar", RESOURCE);
				return set;
			}
			try (BufferedReader r = new BufferedReader(new InputStreamReader(new GZIPInputStream(in), StandardCharsets.UTF_8))) {
				String line;
				while ((line = r.readLine()) != null) {
					line = line.trim();
					if (!line.isEmpty()) set.add(line.toUpperCase(Locale.ROOT));
				}
			}
			// newer words ENABLE doesn't have, such as QI and ZA
			try (InputStream extra = WordweaveDictionary.class.getResourceAsStream(EXTRA)) {
				if (extra != null) {
					try (BufferedReader r = new BufferedReader(new InputStreamReader(extra, StandardCharsets.UTF_8))) {
						String line;
						while ((line = r.readLine()) != null) {
							line = line.trim();
							if (!line.isEmpty() && !line.startsWith("#")) set.add(line.toUpperCase(Locale.ROOT));
						}
					}
				}
			}
			MinigamesClient.LOGGER.info("Minigames: loaded {} Wordweave words", set.size());
		} catch (Exception e) {
			MinigamesClient.LOGGER.error("Minigames: could not load the Wordweave word list", e);
		}
		return set;
	}

	/** The whole word list (upper case), for the computer player. Waits for loading to finish. */
	public static Set<String> words() {
		return future().join();
	}

	public static boolean isReady() {
		CompletableFuture<Set<String>> f = future();
		return f.isDone();
	}

	/** True if the word list loaded and has words in it. */
	public static boolean isAvailable() {
		return isReady() && !future().join().isEmpty();
	}

	/** Checks a word (upper case). Waits for loading to finish if it hasn't yet. */
	public static boolean contains(String word) {
		return future().join().contains(word.toUpperCase(Locale.ROOT));
	}
}
