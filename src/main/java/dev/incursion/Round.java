package dev.incursion;

import dev.incursion.core.Config;
import dev.incursion.core.HangingEnd;
import dev.incursion.core.Orbit;
import dev.incursion.core.PlanetShape;
import dev.incursion.core.RoundRules;
import dev.incursion.core.RoundRules.Outcome;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;

import java.io.IOException;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/** One incursion, from copying the land to sending everyone home. */
final class Round implements Event {
	/** Only the automatic test changes these, because Minecraft's test mode can't load new dimensions. */
	static ResourceKey<Level> PLANET_A = planetKey("universe_a");
	static ResourceKey<Level> PLANET_B = planetKey("universe_b");
	private static final int ENDING_TICKS = 160;
	private static final int FALL_TICKS = 40;
	/** Time the mod may use per tick while preparing, and while the worlds move. A tick is 50 ms. */
	private static final long WORK = 32_000_000L, MOVE = 14_000_000L, CRASH = 28_000_000L;

	static boolean LOUD = false;

	private enum Stage { LOADING, CLEARING, COPYING, SKY, RUNNING, ENDING, CLEANING, DONE }

	private final MinecraftServer server;
	private final ServerLevel source;
	private final BlockPos centre;
	private final Config config;
	private final RoundRules rules;
	private final Planet a, b;
	/** Everyone in the round. The value is true for team B. */
	private final Map<UUID, Boolean> players = new HashMap<>();
	private final Map<UUID, Boolean> chosenTeams;
	/** Players who just crossed and haven't stepped out of the rift yet. */
	private final Set<UUID> inRift = new HashSet<>();

	private Stage stage = Stage.LOADING;
	private int tick;
	private int step;
	/** Round time that has passed. Runs ahead of tick when the countdown is sped up. */
	private int elapsed;
	private int speed = 1;
	private boolean barA, barB;
	/** Planet B as seen from A, and planet A as seen from B. Null when turned off. */
	private SkyPlanet overA, overB;
	/** The upside-down world over each planet. Null unless sky=world. */
	private Ceiling aboveA, aboveB;
	private final HangingEnd end;
	private boolean riftsOpen;
	private Outcome outcome = Outcome.NONE;

	Round(MinecraftServer server, ServerPlayer starter, Config config, int seconds, Map<UUID, Boolean> chosenTeams) {
		this.server = server;
		this.source = starter.level();
		this.centre = starter.blockPosition();
		this.config = config;
		this.chosenTeams = Map.copyOf(chosenTeams);
		this.rules = new RoundRules((seconds > 0 ? seconds : config.roundSeconds()) * 20,
				config.riftOpenPercent(), config.destroyPercent(), config.coreEnabled());
		PlanetShape shape = new PlanetShape(config.radiusChunks(), config.depth(), config.height());
		this.end = config.enemyWorld().equals("end")
				? new HangingEnd(starter.getRandom().nextLong(), 160, Math.min(46, config.height() - 3), shape.blocks() / 2) : null;
		this.a = new Planet("A", server.getLevel(PLANET_A), shape);
		this.b = new Planet("B", server.getLevel(PLANET_B), shape);
		a.keepLoaded(true);
		b.keepLoaded(true);
	}

	private static ResourceKey<Level> planetKey(String name) {
		return ResourceKey.create(Registries.DIMENSION, Identifier.fromNamespaceAndPath(IncursionMod.ID, name));
	}

	public boolean finished() { return stage == Stage.DONE; }
	public boolean hasPlayer(UUID id) { return players.containsKey(id) && (stage == Stage.RUNNING || stage == Stage.ENDING); }

	public void tick() throws IOException {
		tick++;
		switch (stage) {
			case LOADING -> {
				if (a.isLoaded() && b.isLoaded()) {
					next(Stage.CLEARING);
				} else if (tick > 1200) {
					throw new IllegalStateException("The planet dimensions did not load in time");
				}
			}
			case CLEARING -> { if (clearSome()) next(Stage.COPYING); }
			case COPYING -> copySome();
			case SKY -> { if (hangWorlds()) begin(); }
			case RUNNING -> play();
			case ENDING -> end();
			case CLEANING -> { if (clearSome()) shutDown(); }
			case DONE -> { }
		}
	}

	private void next(Stage stage) {
		this.stage = stage;
		tick = 0;
		step = 0;
	}

	private boolean clearSome() {
		if (step == 0) {
			a.removeEntities();
			b.removeEntities();
		}
		for (int i = 0; i < 4 && step < Planet.clearSteps(); i++, step++) {
			a.clear(step);
			b.clear(step);
		}
		if (step < Planet.clearSteps()) return false;
		// Again, for anything the first pass made mobs drop.
		a.removeEntities();
		b.removeEntities();
		return true;
	}

	private void copySome() throws IOException {
		int steps = a.copySteps();
		for (long until = System.nanoTime() + WORK; step < steps && System.nanoTime() < until; step++) {
			a.copy(step, source, centre, false);
			if (end != null) b.generate(step, end);
			else b.copy(step, source, centre, config.mirrorPlanetB());
		}
		if (step < steps) return;
		if (a.health.total() < 1000 || b.health.total() < 1000) {
			throw new IllegalStateException("Too little land was loaded around the start point");
		}
		a.finish(true);
		b.finish(false);
		if (config.sky().equals("world")) {
			int radius = config.skyRadiusChunks() * 16;
			aboveA = new Ceiling(b, a, end != null ? endLand() : copiedLand(config.mirrorPlanetB()), radius, config.startGap());
			aboveB = new Ceiling(a, b, copiedLand(false), radius, config.startGap());
		}
		next(Stage.SKY);
	}

	private boolean hangWorlds() {
		return aboveA == null || (aboveA.build(WORK) && aboveB.build(WORK / 2));
	}

	private Ceiling.Land endLand() {
		return new Ceiling.Land() {
			public int top(int x, int z) { return end.top(x, z); }
			public BlockState block(int x, int height, int z) { return Planet.endBlock(end.block(x, height, z)); }
		};
	}

	/** The land around the start point. Where nothing is loaded, it repeats what is, so nothing new is generated. */
	private Ceiling.Land copiedLand(boolean flipped) {
		int cx = centre.getX() >> 4 << 4, cz = centre.getZ() >> 4 << 4, reach = config.radiusChunks() * 16;
		return new Ceiling.Land() {
			private BlockPos at(int x, int height, int z) {
				if (flipped) x = -x - 1;
				if (!source.hasChunk((cx + x) >> 4, (cz + z) >> 4)) {
					x = Math.floorMod(x, reach * 2) - reach;
					z = Math.floorMod(z, reach * 2) - reach;
				}
				return new BlockPos(cx + x, centre.getY() + height, cz + z);
			}
			public int top(int x, int z) {
				BlockPos probe = at(x, 0, z);
				if (!source.hasChunk(probe.getX() >> 4, probe.getZ() >> 4)) return 0;
				for (int h = config.height() - 1; h > -config.depth(); h--) if (!source.getBlockState(probe.above(h)).isAir()) return h;
				return -config.depth();
			}
			public BlockState block(int x, int height, int z) {
				BlockPos pos = at(x, height, z);
				return source.hasChunk(pos.getX() >> 4, pos.getZ() >> 4) ? source.getBlockState(pos) : null;
			}
		};
	}

	private void begin() throws IOException {
		IncursionMod.LOG.info("Planet A has {} blocks, planet B has {}, {} unloaded chunks were left empty",
				a.health.total(), b.health.total(), a.skippedChunks());

		// Back up everyone before moving anyone.
		for (ServerPlayer player : server.getPlayerList().getPlayers()) {
			if (!player.isAlive()) continue;
			if (PlayerVault.has(server, player.getUUID())) {
				throw new IllegalStateException(player.getScoreboardName() + " still has a backup waiting to be restored");
			}
		}
		for (ServerPlayer player : server.getPlayerList().getPlayers()) {
			if (!player.isAlive()) continue;
			PlayerVault.save(player);
			players.put(player.getUUID(), chosenTeams.getOrDefault(player.getUUID(), false));
		}
		if (config.sky().equals("planet") && config.skyPlanet()) {
			overA = new SkyPlanet(b, a, config.skyDetail(), config.skyPlanetRadius());
			overB = new SkyPlanet(a, b, config.skyDetail(), config.skyPlanetRadius());
			overA.appear(Orbit.at(0, config.orbitsPerRound()));
			overB.appear(Orbit.at(0, config.orbitsPerRound()));
		}
		next(Stage.RUNNING);
		for (ServerPlayer player : server.getPlayerList().getPlayers()) sendToOwnPlanet(player);
		addBar("timer", "Impact", "yellow");
		if (config.fullHud()) {
			addBar("planet_a", "Planet A", "green");
			addBar("planet_b", "Planet B", "red");
			barA = barB = true;
		}
		run(server, "title @a times 30 90 40");
		title("incursion", "white", "");
		sound("minecraft:entity.wither.spawn");
	}

	private void play() {
		int before = rules.totalTicks() - elapsed;
		elapsed = Math.min(rules.totalTicks(), elapsed + speed);
		a.check(tick);
		b.check(tick);
		keepPlayersOnPlanets();

		if (!riftsOpen && rules.riftsOpen(elapsed)) {
			riftsOpen = true;
			run(server, "title @a times 5 40 15");
			note("The rifts are open. Step into the column of light to cross.");
			sound("minecraft:block.end_portal.spawn");
			tell("Rifts: planet A at " + place(a.rift) + ", planet B at " + place(b.rift));
		}
		if (riftsOpen) useRifts();

		int left = rules.totalTicks() - elapsed;
		if (before > 1200 && left <= 1200) note("One minute to impact");
		int second = (left + 19) / 20;
		if (left <= 200 && left > 0 && second != (before + 19) / 20) {
			title("" + second, "red", "");
			sound("minecraft:block.note_block.bass");
		}
		if (tick % 20 == 0) updateBars(left);
		if (aboveA != null) {
			lower(aboveA, a);
			lower(aboveB, b);
		}
		if (overA != null) {
			overA.update(40);
			overB.update(40);
			if (tick % 5 == 0) {
				Orbit now = Orbit.at(elapsed / (double) rules.totalTicks(), config.orbitsPerRound());
				overA.moveTo(now);
				overB.moveTo(now);
			}
		}

		outcome = rules.outcome(elapsed, a.health.destroyedPercent(), a.coreLeft(),
				b.health.destroyedPercent(), b.coreLeft());
		if (outcome != Outcome.NONE) {
			switch (outcome) {
				case A_SURVIVES -> title("Universe A survives", "green", "Planet B is breaking apart");
				case B_SURVIVES -> title("Universe B survives", "green", "Planet A is breaking apart");
				case MUTUAL_DESTRUCTION -> title("Nothing survives", "dark_red", "Both planets broke at once");
				default -> title("Impact", "dark_red", "Both universes are destroyed");
			}
			sound("minecraft:entity.ender_dragon.death");
			removeBars();
			next(Stage.ENDING);
		}
	}

	private void end() {
		keepPlayersOnPlanets();
		boolean impact = outcome == Outcome.IMPACT;
		if (aboveA != null) {
			if (impact) {
				if (tick % 12 == 1 && tick < FALL_TICKS) {
					int gap = config.endGap() - (config.endGap() - 12) * (tick / 12 + 1) / 4;
					if (occupied(a)) aboveA.moveTo(gap);
					if (occupied(b)) aboveB.moveTo(gap);
				}
				if (occupied(a)) aboveA.move(CRASH);
				if (occupied(b)) aboveB.move(CRASH);
			} else if (tick % 3 == 0) {
				if (outcome != Outcome.B_SURVIVES && occupied(a)) aboveA.crumble();
				if (outcome != Outcome.A_SURVIVES && occupied(b)) aboveB.crumble();
			}
		}
		if (overA != null) {
			if (impact && tick < FALL_TICKS && tick % 5 == 0) {
				Orbit now = Orbit.falling((tick + 5) / (double) FALL_TICKS, config.orbitsPerRound());
				overA.moveTo(now);
				overB.moveTo(now);
			}
			if (tick == (impact ? FALL_TICKS : 5)) {
				if (outcome != Outcome.B_SURVIVES) overA.shatter();
				if (outcome != Outcome.A_SURVIVES) overB.shatter();
			}
		}
		if (impact && tick == FALL_TICKS) crash();
		if (impact && config.screenShake() && tick >= FALL_TICKS - 10 && tick < FALL_TICKS + 30) shake();
		if (tick % 5 == 0 && (!impact || tick >= FALL_TICKS)) {
			if (outcome != Outcome.A_SURVIVES) a.strike(8);
			if (outcome != Outcome.B_SURVIVES) b.strike(8);
		}
		if (tick >= ENDING_TICKS) {
			releasePlayers(outcome == Outcome.IMPACT && config.disconnectOnImpact());
			next(Stage.CLEANING);
		}
	}

	private static boolean occupied(Planet planet) { return !planet.level.players().isEmpty(); }

	/** The hanging world comes down in heavy lurches instead of gliding. */
	private void lower(Ceiling above, Planet planet) {
		if (!occupied(planet)) return;
		above.watch(250);
		if (above.isMoving()) {
			above.move(MOVE);
			return;
		}
		double done = elapsed / (double) rules.totalTicks();
		int gap = config.startGap() - (int) ((config.startGap() - config.endGap()) * done) / 4 * 4;
		if (above.moveTo(gap) && tick > 100) {
			planet.run("execute as @a[distance=0..] at @s run playsound minecraft:entity.ender_dragon.growl master @s ~ ~30 ~ 3 0.5");
			planet.run("execute as @a[distance=0..] at @s run playsound minecraft:block.respawn_anchor.deplete master @s ~ ~ ~ 1 0.5");
		}
	}

	private void crash() {
		run(server, "execute as @a at @s run particle minecraft:end_rod ~ ~1.6 ~ 1.5 1.5 1.5 0.4 500 force @s");
		run(server, "execute as @a at @s run particle minecraft:explosion_emitter ~ ~8 ~ 14 6 14 0 30 force @s");
		sound("minecraft:entity.generic.explode");
		sound("minecraft:entity.lightning_bolt.thunder");
	}

	private void shake() {
		double force = 1.6 * (tick % 2 == 0 ? 1 : -1);
		for (UUID id : players.keySet()) {
			ServerPlayer player = server.getPlayerList().getPlayer(id);
			if (player != null && player.isAlive()) {
				run(server, String.format(Locale.ROOT, "execute as %s at @s run tp @s ~ ~ ~ ~%.2f ~%.2f",
						player.getScoreboardName(), force, force * 0.6));
			}
		}
	}

	/** Brings back anyone who respawned at their bed or left through another portal. */
	private void keepPlayersOnPlanets() {
		for (UUID id : players.keySet()) {
			ServerPlayer player = server.getPlayerList().getPlayer(id);
			if (player != null && player.isAlive() && planetOf(player) == null) sendToOwnPlanet(player);
		}
	}

	private void useRifts() {
		if (tick % 4 == 0) {
			a.showRift();
			b.showRift();
		}
		for (UUID id : players.keySet()) {
			ServerPlayer player = server.getPlayerList().getPlayer(id);
			if (player == null || !player.isAlive()) continue;
			Planet here = planetOf(player);
			if (here == null) continue;
			double dx = player.getX() - here.rift.getX() - 0.5, dz = player.getZ() - here.rift.getZ() - 0.5;
			boolean inside = dx * dx + dz * dz < 1.7 * 1.7; // any height, in case the ground was bombed
			if (!inside) {
				inRift.remove(id);
			} else if (inRift.add(id)) {
				Planet there = here == a ? b : a;
				teleport(player, there, there.rift);
			}
		}
	}

	private Planet planetOf(ServerPlayer player) {
		return player.level() == a.level ? a : player.level() == b.level ? b : null;
	}

	private void sendToOwnPlanet(ServerPlayer player) {
		Boolean teamB = players.get(player.getUUID());
		if (teamB == null) return;
		Planet planet = teamB ? b : a;
		teleport(player, planet, planet.home);
	}

	private static void teleport(ServerPlayer player, Planet planet, BlockPos to) {
		BlockPos safe = planet.safe(to);
		teleport(player, planet.dimension(), safe.getX() + 0.5, safe.getY(), safe.getZ() + 0.5,
				player.getYRot(), player.getXRot());
	}

	static void teleport(ServerPlayer player, String dimension, double x, double y, double z, double yaw, double pitch) {
		run(player.level().getServer(), String.format(Locale.ROOT, "execute in %s run tp %s %.3f %.3f %.3f %.2f %.2f",
				dimension, player.getScoreboardName(), x, y, z, yaw, pitch));
	}

	public boolean strike(boolean planetB, int radius) {
		if (stage != Stage.RUNNING) return false;
		(planetB ? b : a).strike(radius);
		return true;
	}

	/** Speeds up the countdown. Returns false when no countdown is running. */
	public boolean setSpeed(int speed) {
		if (stage != Stage.RUNNING) return false;
		this.speed = speed;
		return true;
	}

	/** Only for players in the round, because only they have a backup of their items. */
	public boolean visit(ServerPlayer player, boolean planetB) {
		if (stage != Stage.RUNNING || !players.containsKey(player.getUUID())) return false;
		Planet planet = planetB ? b : a;
		teleport(player, planet, planet.home);
		return true;
	}

	/** For the automatic test. */
	void testMove(ServerLevel level, int gap) {
		Ceiling above = level == a.level ? aboveA : aboveB;
		above.moveTo(gap);
		while (above.isMoving()) above.move(1_000_000_000L);
	}
	int hanging() { return aboveA == null ? 0 : aboveA.blocks(); }
	int skyParts() { return overA == null ? 0 : overA.parts(); }
	public boolean running() { return stage == Stage.RUNNING; }

	public String status() {
		if (stage != Stage.RUNNING) return "Stage: " + stage.name().toLowerCase(Locale.ROOT);
		return String.format(Locale.ROOT, "Impact in %s. Planet A: %.1f%% destroyed, core %d/27. Planet B: %.1f%% destroyed, core %d/27.",
				RoundRules.clock(rules.totalTicks() - elapsed),
				a.health.destroyedPercent(), a.coreLeft(), b.health.destroyedPercent(), b.coreLeft());
	}

	/** Ends the round right away. Leftover land is cleared when the next round starts. */
	public void stopNow() {
		if (stage == Stage.DONE) return;
		releasePlayers(false);
		shutDown();
	}

	private void releasePlayers(boolean kick) {
		// Also covers a start that failed halfway through the backups.
		for (UUID id : players.keySet()) IncursionMod.goHome(id, kick);
		players.clear();
	}

	private void shutDown() {
		removeBars();
		if (overA != null) {
			overA.vanish();
			overB.vanish();
		}
		a.keepLoaded(false);
		b.keepLoaded(false);
		stage = Stage.DONE;
	}

	// ---- messages ----

	public void tell(String text) {
		for (ServerPlayer player : server.getPlayerList().getPlayers()) player.sendSystemMessage(Component.literal(text));
	}
	private void title(String big, String colour, String small) {
		run(server, "title @a subtitle {\"text\":\"" + small + "\"}");
		run(server, "title @a title {\"text\":\"" + big + "\",\"color\":\"" + colour + "\"}");
	}
	/** A quiet line above the hotbar. */
	private void note(String text) { run(server, "title @a actionbar {\"text\":\"" + text + "\"}"); }
	private void sound(String id) {
		run(server, "execute as @a at @s run playsound " + id + " master @s ~ ~ ~ 1 1");
	}
	private static String place(BlockPos pos) { return pos.getX() + " " + pos.getY() + " " + pos.getZ(); }

	private void addBar(String id, String name, String colour) {
		run(server, "bossbar remove incursion:" + id);
		run(server, "bossbar add incursion:" + id + " {\"text\":\"" + name + "\"}");
		run(server, "bossbar set incursion:" + id + " color " + colour);
		run(server, "bossbar set incursion:" + id + " max 1000");
		setBar(id, name, 1000);
		run(server, "bossbar set incursion:" + id + " players @a");
	}
	private void setBar(String id, String text, int value) {
		run(server, "bossbar set incursion:" + id + " value " + Math.clamp(value, 0, 1000));
		run(server, "bossbar set incursion:" + id + " name {\"text\":\"" + text + "\"}");
	}
	private void updateBars(int ticksLeft) {
		setBar("timer", "Impact in " + RoundRules.clock(ticksLeft), (int) (1000L * ticksLeft / rules.totalTicks()));
		if (!barA && hurt(a)) {
			barA = true;
			addBar("planet_a", "Planet A", "green");
		}
		if (!barB && hurt(b)) {
			barB = true;
			addBar("planet_b", "Planet B", "red");
		}
		if (barA) setBar("planet_a", bar(a), life(a));
		if (barB) setBar("planet_b", bar(b), life(b));
		if (tick % 100 == 0) {
			for (String id : new String[] {"timer", "planet_a", "planet_b"}) {
				run(server, "bossbar set incursion:" + id + " players @a");
			}
		}
	}
	private static boolean hurt(Planet p) { return p.health.destroyedPercent() >= 0.1 || p.coreLeft() < 27; }
	private String bar(Planet p) {
		String text = String.format(Locale.ROOT, "Planet %s: %.1f%% of %d%% destroyed",
				p.letter, p.health.destroyedPercent(), config.destroyPercent());
		return config.coreEnabled() ? text + ", core " + p.coreLeft() + "/27" : text;
	}
	private int life(Planet p) {
		return (int) (1000 * (1 - p.health.destroyedPercent() / config.destroyPercent()));
	}
	private void removeBars() {
		for (String id : new String[] {"timer", "planet_a", "planet_b"}) run(server, "bossbar remove incursion:" + id);
	}

	static void run(MinecraftServer server, String command) {
		var source = server.createCommandSourceStack();
		// The automatic test prints every command's result, so a rejected command shows up in the log.
		if (LOUD) IncursionMod.LOG.info("RUN {}", command.length() > 160 ? command.substring(0, 160) : command);
		server.getCommands().performPrefixedCommand(LOUD ? source : source.withSuppressedOutput(), command);
	}
}
