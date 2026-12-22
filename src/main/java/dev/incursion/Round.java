package dev.incursion;

import dev.incursion.core.Config;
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

import java.io.IOException;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/** One incursion, from copying the land to sending everyone home. */
final class Round {
	static final ResourceKey<Level> PLANET_A = planetKey("planet_a");
	static final ResourceKey<Level> PLANET_B = planetKey("planet_b");
	private static final int ENDING_TICKS = 160;
	private static final int COPIES_PER_TICK = 3;

	private enum Stage { LOADING, CLEARING, COPYING, RUNNING, ENDING, CLEANING, DONE }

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
		this.a = new Planet("A", server.getLevel(PLANET_A), shape);
		this.b = new Planet("B", server.getLevel(PLANET_B), shape);
		a.keepLoaded(true);
		b.keepLoaded(true);
	}

	private static ResourceKey<Level> planetKey(String name) {
		return ResourceKey.create(Registries.DIMENSION, Identifier.fromNamespaceAndPath(IncursionMod.ID, name));
	}

	boolean finished() { return stage == Stage.DONE; }
	boolean hasPlayer(UUID id) { return players.containsKey(id) && (stage == Stage.RUNNING || stage == Stage.ENDING); }

	void tick() throws IOException {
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
		for (int i = 0; i < COPIES_PER_TICK && step < steps; i++, step++) {
			a.copy(step, source, centre, false);
			b.copy(step, source, centre, config.mirrorPlanetB());
		}
		if (step >= steps) begin();
	}

	private void begin() throws IOException {
		if (a.health.total() < 1000 || b.health.total() < 1000) {
			throw new IllegalStateException("Too little land was loaded around the start point");
		}
		a.finish(true);
		b.finish(false);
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
		next(Stage.RUNNING);
		for (ServerPlayer player : server.getPlayerList().getPlayers()) sendToOwnPlanet(player);
		addBar("timer", "Impact", "red");
		addBar("planet_a", "Planet A", "green");
		addBar("planet_b", "Planet B", "yellow");
		title("Incursion", "dark_red", "Break the other planet before impact");
		sound("minecraft:entity.wither.spawn");
	}

	private void play() {
		a.check(tick);
		b.check(tick);
		keepPlayersOnPlanets();

		if (!riftsOpen && rules.riftsOpen(tick)) {
			riftsOpen = true;
			title("The rifts are open", "light_purple", "Step into the column of light to cross");
			sound("minecraft:block.end_portal.spawn");
			tell("Rifts: planet A at " + place(a.rift) + ", planet B at " + place(b.rift));
		}
		if (riftsOpen) useRifts();

		int left = rules.totalTicks() - tick;
		if (left == 1200) title("One minute to impact", "gold", "");
		if (left <= 200 && left > 0 && left % 20 == 0) {
			title("" + left / 20, "red", "");
			sound("minecraft:block.note_block.bass");
		}
		if (tick % 20 == 0) updateBars(left);

		outcome = rules.outcome(tick, a.health.destroyedPercent(), a.coreLeft(),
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
		if (tick % 5 == 0) {
			if (outcome != Outcome.A_SURVIVES) a.strike(8);
			if (outcome != Outcome.B_SURVIVES) b.strike(8);
		}
		if (tick >= ENDING_TICKS) {
			releasePlayers(outcome == Outcome.IMPACT && config.disconnectOnImpact());
			next(Stage.CLEANING);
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

	boolean strike(boolean planetB, int radius) {
		if (stage != Stage.RUNNING) return false;
		(planetB ? b : a).strike(radius);
		return true;
	}

	String status() {
		if (stage != Stage.RUNNING) return "Stage: " + stage.name().toLowerCase(Locale.ROOT);
		return String.format(Locale.ROOT, "Impact in %s. Planet A: %.1f%% destroyed, core %d/27. Planet B: %.1f%% destroyed, core %d/27.",
				RoundRules.clock(rules.totalTicks() - tick),
				a.health.destroyedPercent(), a.coreLeft(), b.health.destroyedPercent(), b.coreLeft());
	}

	/** Ends the round right away. Leftover land is cleared when the next round starts. */
	void stopNow() {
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
		a.keepLoaded(false);
		b.keepLoaded(false);
		stage = Stage.DONE;
	}

	// ---- messages ----

	void tell(String text) {
		for (ServerPlayer player : server.getPlayerList().getPlayers()) player.sendSystemMessage(Component.literal(text));
	}
	private void title(String big, String colour, String small) {
		run(server, "title @a subtitle {\"text\":\"" + small + "\"}");
		run(server, "title @a title {\"text\":\"" + big + "\",\"color\":\"" + colour + "\"}");
	}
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
		setBar("planet_a", bar(a), life(a));
		setBar("planet_b", bar(b), life(b));
		if (tick % 100 == 0) {
			for (String id : new String[] {"timer", "planet_a", "planet_b"}) {
				run(server, "bossbar set incursion:" + id + " players @a");
			}
		}
	}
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
		server.getCommands().performPrefixedCommand(server.createCommandSourceStack().withSuppressedOutput(), command);
	}
}
