package dev.incursion;

import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import dev.incursion.core.Config;
import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.entity.event.v1.EntitySleepEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.permissions.Permissions;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.file.Path;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

public final class IncursionMod implements ModInitializer {
	public static final String ID = "incursion";
	public static final Logger LOG = LoggerFactory.getLogger(ID);

	private static Event round;
	/** Teams picked before a round. Anyone who hasn't picked is on team A. */
	private static final Map<UUID, Boolean> onTeamB = new HashMap<>();
	/** Players who must be sent home with their own items as soon as they are alive. */
	private static final Set<UUID> goingHome = new HashSet<>();
	private static final Set<UUID> kickAfterwards = new HashSet<>();

	@Override
	public void onInitialize() {
		CommandRegistrationCallback.EVENT.register((dispatcher, registries, environment) ->
				dispatcher.register(commands()));
		ServerTickEvents.END_SERVER_TICK.register(IncursionMod::tick);
		// A bed on a planet must not replace a player's real respawn point.
		EntitySleepEvents.ALLOW_SETTING_SPAWN.register((player, bed) ->
				!player.level().dimension().equals(Round.PLANET_A) && !player.level().dimension().equals(Round.PLANET_B));
		ServerPlayConnectionEvents.JOIN.register((handler, sender, server) -> {
			// Covers players who left mid-round, and worlds closed mid-round.
			UUID id = handler.player.getUUID();
			boolean stillPlaying = round != null && round.hasPlayer(id);
			if (!stillPlaying && PlayerVault.has(server, id)) goingHome.add(id);
		});
		ServerLifecycleEvents.SERVER_STARTED.register(server -> {
			// The game closed or crashed in the middle of an incursion: put the land back first.
			try {
				WorldBackup left = WorldBackup.unfinished(server);
				if (left != null) {
					LOG.info("Restoring the land from an unfinished incursion");
					left.restoreEverything();
				}
			} catch (Exception e) {
				LOG.error("Could not restore the land from an unfinished incursion. The backup was kept", e);
			}
		});
		ServerLifecycleEvents.SERVER_STOPPING.register(server -> {
			if (round != null) round.stopNow();
			sendEveryoneHome(server);
			round = null;
			onTeamB.clear();
			goingHome.clear();
			kickAfterwards.clear();
		});
	}

	/** For the automatic test. */
	static boolean isRunning() { return round != null && round.running(); }

	private static void tick(MinecraftServer server) {
		if (round != null) {
			try {
				round.tick();
			} catch (Exception e) {
				LOG.error("The incursion was stopped by an error", e);
				round.tell("The incursion was stopped by an error. Everyone is going home.");
				round.stopNow();
			}
			if (round.finished()) round = null;
		}
		if (!goingHome.isEmpty()) sendEveryoneHome(server);
	}

	static void goHome(UUID player, boolean kick) {
		goingHome.add(player);
		if (kick) kickAfterwards.add(player);
	}

	private static void sendEveryoneHome(MinecraftServer server) {
		for (UUID id : Set.copyOf(goingHome)) {
			ServerPlayer player = server.getPlayerList().getPlayer(id);
			if (player == null) {
				// Offline: their backup stays on disk until they join again.
				goingHome.remove(id);
				kickAfterwards.remove(id);
				continue;
			}
			if (!player.isAlive()) continue;
			goingHome.remove(id);
			boolean kick = kickAfterwards.remove(id);
			try {
				PlayerVault.restore(player);
			} catch (Exception e) {
				LOG.error("Could not restore {}. Their backup was kept on disk", player.getScoreboardName(), e);
				player.sendSystemMessage(Component.literal(
						"Incursion could not restore your items. Your backup is still in the world folder."));
				continue;
			}
			if (kick) {
				Round.run(server, "kick " + player.getScoreboardName()
						+ " Both universes were destroyed. Your original world is safe.");
			}
		}
	}

	private static LiteralArgumentBuilder<CommandSourceStack> commands() {
		return Commands.literal("incursion")
				.requires(source -> source.permissions().hasPermission(Permissions.COMMANDS_GAMEMASTER))
				.then(Commands.literal("start")
						.executes(c -> start(c.getSource(), 0))
						.then(Commands.argument("seconds", IntegerArgumentType.integer(30, 7200))
								.executes(c -> start(c.getSource(), IntegerArgumentType.getInteger(c, "seconds")))))
				.then(Commands.literal("stop").executes(c -> {
					if (round == null) return fail(c.getSource(), "No incursion is running.");
					round.stopNow();
					return say(c.getSource(), "Incursion stopped.");
				}))
				.then(Commands.literal("status").executes(c ->
						say(c.getSource(), round == null ? "No incursion is running." : round.status())))
				.then(Commands.literal("team").then(Commands.argument("team", StringArgumentType.word())
						.executes(c -> {
							Boolean b = teamB(StringArgumentType.getString(c, "team"));
							if (b == null) return fail(c.getSource(), "Choose a or b.");
							if (round != null) return fail(c.getSource(), "Pick teams before the incursion starts.");
							onTeamB.put(c.getSource().getPlayerOrException().getUUID(), b);
							return say(c.getSource(), "You will defend planet " + (b ? "B" : "A") + ".");
						})))
				.then(Commands.literal("speed").then(Commands.argument("times", IntegerArgumentType.integer(1, 50))
						.executes(c -> {
							int times = IntegerArgumentType.getInteger(c, "times");
							if (round == null || !round.setSpeed(times)) return fail(c.getSource(), "Wait until the countdown is running.");
							return say(c.getSource(), "The countdown now runs " + times + "x as fast.");
						})))
				.then(Commands.literal("visit").then(Commands.argument("planet", StringArgumentType.word())
						.executes(c -> {
							Boolean b = teamB(StringArgumentType.getString(c, "planet"));
							if (b == null) return fail(c.getSource(), "Choose a or b.");
							if (round == null || !round.visit(c.getSource().getPlayerOrException(), b)) {
								return fail(c.getSource(), "You can visit once you are in a running round.");
							}
							return say(c.getSource(), "Welcome to planet " + (b ? "B" : "A") + ".");
						})))
				.then(Commands.literal("strike").then(Commands.argument("planet", StringArgumentType.word())
						.executes(c -> strike(c.getSource(), StringArgumentType.getString(c, "planet"), 20))
						.then(Commands.argument("radius", IntegerArgumentType.integer(2, 32))
								.executes(c -> strike(c.getSource(), StringArgumentType.getString(c, "planet"),
										IntegerArgumentType.getInteger(c, "radius"))))));
	}

	private static int start(CommandSourceStack source, int seconds)
			throws com.mojang.brigadier.exceptions.CommandSyntaxException {
		ServerPlayer starter = source.getPlayerOrException();
		MinecraftServer server = source.getServer();
		if (round != null) return fail(source, "An incursion is already running.");
		if (server.isHardcore()) return fail(source, "Incursions are off in hardcore, because deaths there are permanent.");
		if (starter.level().dimension().equals(Round.PLANET_A) || starter.level().dimension().equals(Round.PLANET_B)) {
			return fail(source, "Go back to your own world first.");
		}
		if (server.getLevel(Round.PLANET_A) == null || server.getLevel(Round.PLANET_B) == null) {
			return fail(source, "The planet dimensions are missing. Restart the world with the mod installed.");
		}
		try {
			Path file = FabricLoader.getInstance().getConfigDir().resolve("incursion.properties");
			Config config = Config.load(file);
			boolean own = config.mode().equals("world") || (config.mode().equals("auto") && !server.isDedicatedServer());
			if (own) {
				if (!starter.level().dimension().equals(net.minecraft.world.level.Level.OVERWORLD)) {
					return fail(source, "Start this in the Overworld.");
				}
				if (PlayerVault.has(server, starter.getUUID())) return fail(source, "Your items from the last round are still being restored.");
				round = new WorldRound(server, starter, config, seconds);
				return say(source, "Saving your world first. Then look up.");
			}
			round = new Round(server, starter, config, seconds, onTeamB);
		} catch (Exception e) {
			LOG.error("Could not start an incursion", e);
			return fail(source, "Could not start: " + e.getMessage());
		}
		return say(source, "Copying the land around you onto two planets. Stay where you are.");
	}

	private static int strike(CommandSourceStack source, String planet, int radius) {
		Boolean b = teamB(planet);
		if (b == null) return fail(source, "Choose a or b.");
		if (round == null || !round.strike(b, radius)) return fail(source, "Wait until the countdown is running. In your own world, only planet b can be hit.");
		return say(source, "Test strike on planet " + (b ? "B" : "A") + ".");
	}

	private static Boolean teamB(String text) {
		return text.equalsIgnoreCase("b") ? Boolean.TRUE : text.equalsIgnoreCase("a") ? Boolean.FALSE : null;
	}
	private static int say(CommandSourceStack source, String text) {
		source.sendSuccess(() -> Component.literal(text), false);
		return 1;
	}
	private static int fail(CommandSourceStack source, String text) {
		source.sendFailure(Component.literal(text));
		return 0;
	}
}
