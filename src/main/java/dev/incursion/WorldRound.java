package dev.incursion;

import dev.incursion.core.Config;
import dev.incursion.core.Globe;
import dev.incursion.core.RoundRules;
import dev.incursion.core.RoundRules.Outcome;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.gamerules.GameRules;

import java.io.IOException;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

/**
 * An incursion inside the player's own world. Another Earth appears overhead and sinks toward the
 * ground. Win, and the world and everything taken from the planet stay. Lose, and the impact
 * destroys the land, which then returns from a backup.
 */
final class WorldRound implements Event {
	private static final int STEP = 2, ENDING_TICKS = 150, LAST_GAP = 7;
	private static final long WORK = 34_000_000L, MOVE = 14_000_000L, WATCH = 2_500_000L;

	private enum Stage { LOADING, SAVING, SHAPING, BUILDING, RUNNING, ENDING, REMOVING, DRYING, RESTORING, DONE }

	private final MinecraftServer server;
	private final ServerLevel level;
	private final BlockPos start;
	private final Config config;
	private final RoundRules rules;
	private final WorldBackup backup;
	private final int radius, firstMiddle, lastMiddle;
	private final CompletableFuture<Globe> shaping;
	private final Set<UUID> players = new HashSet<>();
	private final Map<UUID, Integer> carried = new HashMap<>();
	private final Set<UUID> lifted = new HashSet<>();
	private final Random random = new Random();

	private Earth earth;
	private Stage stage = Stage.LOADING;
	private Outcome outcome = Outcome.NONE;
	private int tick, elapsed, speed = 1;
	private boolean changed, open, bar;

	WorldRound(MinecraftServer server, ServerPlayer starter, Config config, int seconds) {
		this.server = server;
		this.level = starter.level();
		this.start = starter.blockPosition();
		this.config = config;
		this.rules = new RoundRules((seconds > 0 ? seconds : config.roundSeconds()) * 20, config.riftOpenPercent(),
				config.planetDestroyPercent(), config.coreEnabled());
		int ceiling = level.getMinY() + Math.min(384, level.getChunk(start.getX() >> 4, start.getZ() >> 4).getSections().length * 16);
		int room = ceiling - start.getY() - Globe.MARGIN * 2 - 14;
		this.radius = Math.min(config.planetRadius(), room / 2);
		if (radius < 30) throw new IllegalStateException("There isn't enough sky here. Go lower and try again");
		this.firstMiddle = Math.min(ceiling - Globe.MARGIN - radius, start.getY() + radius + 46);
		this.lastMiddle = start.getY() + radius + LAST_GAP;
		this.backup = new WorldBackup(level, start, server.getGameRules().get(GameRules.SPAWN_MONSTERS));
		long seed = starter.getRandom().nextLong();
		this.shaping = CompletableFuture.supplyAsync(() -> new Globe(radius, seed));
		backup.keepLoaded(true);
	}

	public boolean finished() { return stage == Stage.DONE; }
	public boolean running() { return stage == Stage.RUNNING; }
	public boolean hasPlayer(UUID id) { return players.contains(id) && (stage == Stage.RUNNING || stage == Stage.ENDING); }

	public void tick() throws IOException {
		tick++;
		switch (stage) {
			case LOADING -> {
				if (backup.isLoaded()) next(Stage.SAVING);
				else if (tick > 1200) throw new IllegalStateException("The land around you did not load in time");
			}
			case SAVING -> {
				if (!backup.save(WORK)) return;
				for (ServerPlayer player : level.players()) if (player.isAlive()) PlayerVault.save(player);
				backup.writeNote();
				changed = true;
				next(Stage.SHAPING);
			}
			case SHAPING -> {
				if (!shaping.isDone()) return;
				earth = new Earth(level, shaping.join(), start.getX(), start.getZ(), firstMiddle);
				// Low sun, so its light shines between the two worlds.
				run("time set " + (backup.clock / 24000 * 24000 + 12450));
				run("time pause");
				run("weather clear");
				run("gamerule spawn_monsters false");
				sound("minecraft:entity.wither.spawn", 0.5);
				next(Stage.BUILDING);
			}
			case BUILDING -> {
				light();
				if (tick % 10 == 0) note("Another Earth is breaking through: " + (int) (earth.builtPart() * 100) + "%");
				if (earth.build(WORK)) begin();
			}
			case RUNNING -> play();
			case ENDING -> end();
			case REMOVING -> {
				if (!earth.remove(WORK)) return;
				backup.rewind();
				next(outcome == Outcome.A_SURVIVES ? Stage.DRYING : Stage.RESTORING);
			}
			case DRYING -> {
				if (!backup.dryUp(start.getY() - 40, WORK)) return;
				for (UUID id : players) PlayerVault.discard(server, id);
				finish();
				tell("You saved your universe. Everything you took from the other Earth is yours.");
			}
			case RESTORING -> {
				if (!backup.restore(WORK)) return;
				sendHome();
				finish();
				tell("Your world was saved before the incursion, so everything is back.");
			}
			case DONE -> { }
		}
	}

	private void next(Stage stage) {
		this.stage = stage;
		tick = 0;
	}

	private void begin() {
		for (ServerPlayer player : level.players()) if (PlayerVault.has(server, player.getUUID())) players.add(player.getUUID());
		IncursionMod.LOG.info("The other Earth has {} blocks and a radius of {}", earth.total(), radius);
		next(Stage.RUNNING);
		run("bossbar remove incursion:timer");
		run("bossbar add incursion:timer {\"text\":\"Impact\"}");
		run("bossbar set incursion:timer color yellow");
		run("bossbar set incursion:timer max 1000");
		run("bossbar set incursion:timer players @a");
		run("title @a times 30 90 40");
		run("title @a subtitle {\"text\":\"\"}");
		run("title @a title {\"text\":\"incursion\",\"color\":\"white\"}");
		run("execute in " + level.dimension().identifier() + " positioned " + start.getX() + " " + earth.landing() + " " + start.getZ()
				+ " run summon minecraft:cow ~3 ~2 ~");
		for (String animal : new String[] {"sheep", "cow", "pig", "sheep"}) {
			run("execute in " + level.dimension().identifier() + " run summon minecraft:" + animal + " " + (start.getX() + random.nextInt(9) - 4)
					+ " " + (earth.landing() + 3) + " " + (start.getZ() + random.nextInt(9) - 4));
		}
	}

	private void play() {
		light();
		int before = rules.totalTicks() - elapsed;
		elapsed = Math.min(rules.totalTicks(), elapsed + speed);
		int left = rules.totalTicks() - elapsed;

		if (earth.isMoving()) {
			earth.move(MOVE);
		} else {
			earth.watch(WATCH);
			int middle = firstMiddle - (int) ((firstMiddle - lastMiddle) * (elapsed / (double) rules.totalTicks())) / STEP * STEP;
			if (middle != earth.middle()) {
				earth.sinkTo(middle);
				sound("minecraft:block.respawn_anchor.deplete", 0.5);
				if (tick % 3 == 0) sound("minecraft:entity.warden.heartbeat", 0.5);
			}
		}
		carry();
		if (!open && rules.riftsOpen(elapsed)) {
			open = true;
			note("A beam connects the two worlds. Step into it to rise. Sneak to come down slowly.");
			sound("minecraft:block.end_portal.spawn", 1);
			tell("The beam is at " + beamX() + " " + start.getZ() + ".");
		}
		if (open) beam();

		if (before > 1200 && left <= 1200) note("One minute to impact");
		int second = (left + 19) / 20;
		if (left <= 200 && left > 0 && second != (before + 19) / 20) {
			run("title @a times 0 15 5");
			run("title @a title {\"text\":\"" + second + "\",\"color\":\"red\"}");
			sound("minecraft:block.note_block.bass", 1);
		}
		if (tick % 20 == 0) bars(left);

		outcome = rules.outcome(elapsed, 0, 27, earth.destroyedPercent(), earth.coreLeft());
		if (outcome == Outcome.NONE) return;
		removeBars();
		run("title @a times 10 70 20");
		if (outcome == Outcome.A_SURVIVES) run("title @a title {\"text\":\"Your universe survives\",\"color\":\"green\"}");
		sound("minecraft:entity.ender_dragon.death", 1);
		next(Stage.ENDING);
	}

	private void end() {
		light();
		if (outcome == Outcome.A_SURVIVES) {
			if (earth.isMoving()) earth.move(MOVE);
			if (tick % 3 == 0) earth.strike(10 + random.nextInt(9), true);
			carry();
			run("effect give @a minecraft:slow_falling 10 0 true");
		} else {
			if (tick <= 45) {
				if (!earth.isMoving()) earth.sinkTo(earth.middle() - 4);
				earth.move(WORK);
			}
			if (tick % 4 == 0) crater(7 + random.nextInt(6));
			if (tick == 20) {
				run("execute as @a at @s run particle minecraft:end_rod ~ ~1.6 ~ 1.5 1.5 1.5 0.4 500 force @s");
				run("title @a title {\"text\":\"Impact\",\"color\":\"dark_red\"}");
				sound("minecraft:entity.lightning_bolt.thunder", 0.5);
			}
			if (config.screenShake() && tick < 60) {
				double force = tick % 2 == 0 ? 1.6 : -1.6;
				run(String.format(Locale.ROOT, "execute as @a at @s run tp @s ~ ~ ~ ~%.1f ~%.1f", force, force * 0.6));
			}
		}
		if (tick >= ENDING_TICKS) next(Stage.REMOVING);
	}

	/** Tears up the real ground. Only used after a loss, just before the backup is put back. */
	private void crater(int size) {
		double a = random.nextDouble() * Math.PI * 2, out = Math.sqrt(random.nextDouble()) * 70;
		int x = start.getX() + (int) (Math.cos(a) * out), z = start.getZ() + (int) (Math.sin(a) * out), y = earth.ground(x, z);
		for (int dy = -size; dy <= size; dy++) for (int dz = -size; dz <= size; dz++) for (int dx = -size; dx <= size; dx++) {
			if (dx * dx + dy * dy + dz * dz > size * size) continue;
			BlockPos pos = new BlockPos(x + dx, y + dy, z + dz);
			if (!backup.covers(pos.getX(), pos.getZ()) || pos.getY() < start.getY() - 40 || earth.owns(pos)) continue;
			BlockState state = level.getBlockState(pos);
			if (!state.isAir() && !state.is(Blocks.BEDROCK)) level.setBlock(pos, Blocks.AIR.defaultBlockState(), Planet.QUIET);
		}
		in("particle minecraft:explosion_emitter " + x + " " + y + " " + z + " 3 2 3 0 5 force");
		in("playsound minecraft:entity.generic.explode master @a " + x + " " + y + " " + z + " 10 0.6");
	}

	/** Moves people who are on or in the planet along with it, so they are never crushed. */
	private void carry() {
		for (ServerPlayer player : level.players()) {
			int x = player.blockPosition().getX(), z = player.blockPosition().getZ(), now = earth.middleAt(x, z);
			double dx = player.getX() - start.getX(), dy = player.getY() - now, dz = player.getZ() - start.getZ();
			boolean on = dx * dx + dy * dy + dz * dz < (radius + 14.0) * (radius + 14.0) && player.getY() > earth.ground(x, z) + 4;
			Integer was = carried.put(player.getUUID(), now);
			// The column can differ because the person walked, so only accept a normal sinking step.
			if (on && was != null && was - now == STEP) {
				run("execute as " + player.getScoreboardName() + " at @s run tp @s ~ ~-" + STEP + " ~");
			}
		}
	}

	private int beamX() { return start.getX() + Globe.SHAFT_X; }

	private void beam() {
		double x = beamX() + 0.5, z = start.getZ() + 0.5;
		int ground = earth.ground(beamX(), start.getZ()), top = earth.middle() + radius + 14;
		if (tick % 4 == 0) {
			int middle = (ground + top) / 2, spread = (top - ground) / 4;
			in("particle minecraft:end_rod " + x + " " + middle + " " + z + " 0.3 " + spread + " 0.3 0 60 force");
			in("particle minecraft:portal " + x + " " + (ground + 2) + " " + z + " 1.5 1 1.5 0.4 40 force");
		}
		if (tick % 5 != 0) return;
		for (ServerPlayer player : level.players()) {
			double dx = player.getX() - x, dz = player.getZ() - z;
			boolean inside = dx * dx + dz * dz < 3.2 * 3.2 && player.getY() < top;
			String name = player.getScoreboardName();
			if (inside && !player.isShiftKeyDown()) {
				lifted.add(player.getUUID());
				run("effect give " + name + " minecraft:levitation 1 14 true");
			} else if (lifted.contains(player.getUUID())) {
				run("effect clear " + name + " minecraft:levitation");
				run("effect give " + name + " minecraft:slow_falling 15 0 true");
				if (!inside) lifted.remove(player.getUUID());
			}
		}
	}

	/** The planet blocks the sky, so this keeps the ground dim instead of pitch black. */
	private void light() {
		if (tick % 100 == 1) run("effect give @a minecraft:night_vision 30 0 true");
	}

	public boolean strike(boolean planetB, int size) {
		if (stage != Stage.RUNNING || !planetB) return false;
		earth.strike(size, true);
		return true;
	}
	public boolean setSpeed(int speed) {
		if (stage != Stage.RUNNING) return false;
		this.speed = speed;
		return true;
	}
	public boolean visit(ServerPlayer player, boolean planetB) {
		if (stage != Stage.RUNNING || player.level() != level) return false;
		int y = planetB ? earth.landing() : start.getY();
		carried.remove(player.getUUID());
		Round.teleport(player, level.dimension().identifier().toString(), start.getX() + 0.5, y, start.getZ() + 0.5,
				player.getYRot(), player.getXRot());
		return true;
	}

	/** For the automatic test. */
	Earth earth() { return earth; }

	public String status() {
		if (stage != Stage.RUNNING) return "Stage: " + stage.name().toLowerCase(Locale.ROOT);
		return String.format(Locale.ROOT, "Impact in %s. The other Earth: %.1f%% of %d%% destroyed, core %d/27.",
				RoundRules.clock(rules.totalTicks() - elapsed), earth.destroyedPercent(), config.planetDestroyPercent(), earth.coreLeft());
	}

	/** Puts the land back at once. Also runs when the world is closed in the middle of a round. */
	public void stopNow() {
		if (stage == Stage.DONE) return;
		try {
			if (changed) {
				backup.restoreEverything();
				sendHome();
			}
		} catch (IOException e) {
			IncursionMod.LOG.error("Could not finish restoring the world. It will be tried again when the world opens", e);
		}
		changed = false;
		clearEffects();
		backup.keepLoaded(false);
		stage = Stage.DONE;
	}

	private void sendHome() {
		for (ServerPlayer player : server.getPlayerList().getPlayers()) {
			if (PlayerVault.has(server, player.getUUID())) IncursionMod.goHome(player.getUUID(), false);
		}
	}

	private void finish() throws IOException {
		backup.restoreSky();
		clearEffects();
		server.saveEverything(true, true, true);
		WorldBackup.eraseNote(server);
		changed = false;
		backup.keepLoaded(false);
		stage = Stage.DONE;
	}

	private void clearEffects() {
		removeBars();
		run("effect clear @a minecraft:night_vision");
		run("effect clear @a minecraft:levitation");
	}

	private void bars(int left) {
		run("bossbar set incursion:timer value " + (int) (1000L * left / rules.totalTicks()));
		run("bossbar set incursion:timer name {\"text\":\"Impact in " + RoundRules.clock(left) + "\"}");
		double done = earth.destroyedPercent();
		int core = earth.coreLeft();
		if (!bar && (done >= 0.1 || core < 27)) {
			bar = true;
			run("bossbar remove incursion:planet_b");
			run("bossbar add incursion:planet_b {\"text\":\"The other Earth\"}");
			run("bossbar set incursion:planet_b color blue");
			run("bossbar set incursion:planet_b max 1000");
			run("bossbar set incursion:planet_b players @a");
		}
		if (bar) {
			run("bossbar set incursion:planet_b value " + (int) Math.clamp(1000 * (1 - done / config.planetDestroyPercent()), 0, 1000));
			run(String.format(Locale.ROOT, "bossbar set incursion:planet_b name {\"text\":\"The other Earth: %.1f%% of %d%% destroyed, core %d/27\"}",
					done, config.planetDestroyPercent(), core));
		}
	}
	private void removeBars() {
		run("bossbar remove incursion:timer");
		run("bossbar remove incursion:planet_b");
	}

	public void tell(String text) {
		for (ServerPlayer player : server.getPlayerList().getPlayers()) player.sendSystemMessage(Component.literal(text));
	}
	private void note(String text) { run("title @a actionbar {\"text\":\"" + text + "\"}"); }
	private void sound(String id, double pitch) { run("execute as @a at @s run playsound " + id + " master @s ~ ~ ~ 1 " + pitch); }
	private void in(String command) { run("execute in " + level.dimension().identifier() + " run " + command); }
	private void run(String command) { Round.run(server, command); }
}
