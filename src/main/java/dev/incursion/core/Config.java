package dev.incursion.core;

import java.io.IOException;
import java.io.Reader;
import java.io.Writer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Properties;

/** Settings from config/incursion.properties. Read again at the start of every round. */
public record Config(int roundSeconds, int riftOpenPercent, int destroyPercent, boolean coreEnabled,
		int radiusChunks, int depth, int height, boolean mirrorPlanetB, boolean disconnectOnImpact) {

	public static Config load(Path file) throws IOException {
		Properties p = new Properties();
		if (Files.exists(file)) {
			try (Reader r = Files.newBufferedReader(file)) { p.load(r); }
		}
		Config c = new Config(
				number(p, "roundSeconds", 600, 30, 7200),
				number(p, "riftOpenPercent", 30, 0, 95),
				number(p, "destroyPercent", 60, 1, 100),
				bool(p, "coreEnabled", true),
				number(p, "radiusChunks", 3, 2, 6),
				number(p, "depth", 32, 16, 64),
				number(p, "height", 48, 16, 128),
				bool(p, "mirrorPlanetB", true),
				bool(p, "disconnectOnImpact", true));
		if (!Files.exists(file)) c.save(file);
		return c;
	}

	private void save(Path file) throws IOException {
		Files.createDirectories(file.getParent());
		try (Writer w = Files.newBufferedWriter(file)) {
			w.write("""
					# Incursion settings. Changes apply to the next round.
					# Length of a round, 30 to 7200 seconds
					roundSeconds=%d
					# How much of the round passes before the rifts open, 0 to 95
					riftOpenPercent=%d
					# How much of a planet must be gone before it breaks, 1 to 100
					destroyPercent=%d
					# If true, mining out all 27 core blocks also breaks a planet
					coreEnabled=%b
					# Planet radius in chunks, 2 to 6. Bigger planets take longer to copy
					radiusChunks=%d
					# Blocks copied below and above where you stand
					depth=%d
					height=%d
					# Flip planet B left to right. Its chests are then empty
					mirrorPlanetB=%b
					# Kick players after an impact. The single-player host is not kicked
					disconnectOnImpact=%b
					""".formatted(roundSeconds, riftOpenPercent, destroyPercent, coreEnabled,
					radiusChunks, depth, height, mirrorPlanetB, disconnectOnImpact));
		}
	}

	private static int number(Properties p, String key, int normal, int min, int max) {
		try {
			return Math.clamp(Integer.parseInt(p.getProperty(key, "" + normal).trim()), min, max);
		} catch (NumberFormatException e) {
			return normal;
		}
	}
	private static boolean bool(Properties p, String key, boolean normal) {
		return Boolean.parseBoolean(p.getProperty(key, "" + normal).trim());
	}
}
