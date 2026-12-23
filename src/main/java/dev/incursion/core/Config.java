package dev.incursion.core;

import java.io.IOException;
import java.io.Reader;
import java.io.Writer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Properties;

/** Settings from config/incursion.properties. Read again at the start of every round. */
public record Config(int roundSeconds, int riftOpenPercent, int destroyPercent, boolean coreEnabled,
		int radiusChunks, int depth, int height, boolean mirrorPlanetB, boolean disconnectOnImpact,
		boolean skyPlanet, int skyPlanetRadius, int skyDetail, int orbitsPerRound, boolean screenShake,
		String sky, String enemyWorld, int skyRadiusChunks, int startGap, int endGap, boolean fullHud,
		String mode, int planetRadius, int planetDestroyPercent) {

	private static final int SETTINGS = 24, VERSION = 4;

	public static Config load(Path file) throws IOException {
		Properties p = new Properties();
		if (Files.exists(file)) {
			try (Reader r = Files.newBufferedReader(file)) { p.load(r); }
		}
		int version = number(p, "configVersion", 0, 0, 999);
		// Version 4 no longer uses the End-like world unless someone asks for it.
		if (version < 4) p.replace("enemyWorld", "end", "mirror");
		if (version < 4) p.remove("configVersion");
		if (version < 3 && !p.isEmpty()) {
			// Version 3 has bigger worlds. Anything the player changed themselves is kept.
			p.replace("radiusChunks", "3", "6");
			p.replace("height", "48", "72");
		}
		Config c = new Config(
				number(p, "roundSeconds", 600, 30, 7200),
				number(p, "riftOpenPercent", 30, 0, 95),
				number(p, "destroyPercent", 60, 1, 100),
				bool(p, "coreEnabled", true),
				number(p, "radiusChunks", 6, 2, 6),
				number(p, "depth", 32, 16, 64),
				number(p, "height", 72, 16, 88),
				bool(p, "mirrorPlanetB", true),
				bool(p, "disconnectOnImpact", true),
				bool(p, "skyPlanet", true),
				number(p, "skyPlanetRadius", 16, 6, 32),
				number(p, "skyDetail", 16, 8, 24),
				number(p, "orbitsPerRound", 4, 0, 40),
				bool(p, "screenShake", true),
				choice(p, "sky", "world", "planet", "off"),
				choice(p, "enemyWorld", "mirror", "end"),
				number(p, "skyRadiusChunks", 8, 3, 8),
				number(p, "startGap", 84, 60, 130),
				number(p, "endGap", 50, 30, 60),
				bool(p, "fullHud", false),
				choice(p, "mode", "auto", "world", "dimensions"),
				number(p, "planetRadius", 92, 30, 94),
				number(p, "planetDestroyPercent", 40, 1, 100));
		// Also adds settings that are new since the file was made, and keeps the player's own values.
		if (p.size() < SETTINGS) c.save(file);
		return c;
	}

	private void save(Path file) throws IOException {
		Files.createDirectories(file.getParent());
		try (Writer w = Files.newBufferedWriter(file)) {
			w.write("""
					# Incursion settings. Changes apply to the next round.
					# Where it happens: world (in your own world), dimensions (two separate copies, for servers)
					# or auto (world in single player, dimensions on a server)
					mode=%s
					# Only for mode=world: size of the other Earth, 30 to 94, and how much must be destroyed
					planetRadius=%d
					planetDestroyPercent=%d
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
					# Only for sky=planet: false hides the small planet
					skyPlanet=%b
					# Size of the planet in the sky, 6 to 32
					skyPlanetRadius=%d
					# How detailed it is, 8 to 24. Higher looks better but is slower
					skyDetail=%d
					# How many times it circles you in one round, 0 to 40
					orbitsPerRound=%d
					# Shake the screen during an impact
					screenShake=%b
					# What hangs over you: world (a whole world, upside down), planet (a small one that orbits) or off
					sky=%s
					# Only for mode=dimensions: mirror (your own land, flipped) or end (pale land with dark pillars)
					enemyWorld=%s
					# How far the hanging world reaches, in chunks, 3 to 8. Lower this first if the game lags
					skyRadiusChunks=%d
					# Blocks between the two worlds at the start (60 to 130) and just before impact (30 to 60)
					startGap=%d
					endGap=%d
					# Always show all three bars. If false, planets get a bar once they are damaged
					fullHud=%b
					configVersion=%d
					""".formatted(mode, planetRadius, planetDestroyPercent, roundSeconds, riftOpenPercent, destroyPercent, coreEnabled,
					radiusChunks, depth, height, mirrorPlanetB, disconnectOnImpact,
					skyPlanet, skyPlanetRadius, skyDetail, orbitsPerRound, screenShake,
					sky, enemyWorld, skyRadiusChunks, startGap, endGap, fullHud, VERSION));
		}
	}

	private static int number(Properties p, String key, int normal, int min, int max) {
		try {
			return Math.clamp(Integer.parseInt(p.getProperty(key, "" + normal).trim()), min, max);
		} catch (NumberFormatException e) {
			return normal;
		}
	}
	/** The first choice is the normal one. */
	private static String choice(Properties p, String key, String... choices) {
		String value = p.getProperty(key, choices[0]).trim().toLowerCase(java.util.Locale.ROOT);
		return java.util.List.of(choices).contains(value) ? value : choices[0];
	}
	private static boolean bool(Properties p, String key, boolean normal) {
		return Boolean.parseBoolean(p.getProperty(key, "" + normal).trim());
	}
}
