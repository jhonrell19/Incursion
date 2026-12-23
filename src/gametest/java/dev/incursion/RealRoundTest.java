package dev.incursion;

import dev.incursion.core.Config;
import net.fabricmc.fabric.api.entity.FakePlayer;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;

import java.nio.file.Files;
import java.util.Map;

/** Plays whole rounds in the real game and reads the real worlds to see what happened. */
public final class RealRoundTest {
	private Round round;
	private int stage, waited;
	private long started;
	private WorldRound own;
	private int middle, gold, pause;

	private static void check(boolean ok, String what) {
		if (!ok) throw new IllegalStateException("INCURSION-FAIL " + what);
		IncursionMod.LOG.info("INCURSION-OK {}", what);
	}

	@GameTest(maxTicks = 20000)
	public void wholeRounds(GameTestHelper helper) throws Exception {
		ServerLevel home = helper.getLevel();
		MinecraftServer server = home.getServer();
		// Test mode only loads the three normal dimensions, so two of them stand in for the planets.
		Round.PLANET_A = net.minecraft.world.level.Level.END;
		Round.PLANET_B = net.minecraft.world.level.Level.NETHER;
		ServerLevel a = server.getLevel(Round.PLANET_A), b = server.getLevel(Round.PLANET_B);
		check(a != null && b != null, "planet dimensions exist");

		Round.LOUD = true;
		Round.run(server, "execute in minecraft:overworld run forceload add 960 960 1071 1071");
		for (int x = 960; x < 1072; x += 16) for (int z = 960; z < 1072; z += 16) {
			Round.run(server, "fill " + x + " -40 " + z + " " + (x + 15) + " 0 " + (z + 15) + " minecraft:stone");
			Round.run(server, "fill " + x + " 1 " + z + " " + (x + 15) + " 1 " + (z + 15) + " minecraft:grass_block");
		}
		Round.run(server, "setblock 1020 2 1010 minecraft:chest[facing=east]{Items:[{Slot:0b,id:\"minecraft:diamond\",count:5}]}");
		Round.run(server, "setblock 1021 2 1010 minecraft:oak_stairs[facing=east]");

		FakePlayer player = FakePlayer.get(home);
		player.setPos(1010.5, 2, 1010.5);

		// Items must survive a save and a restore exactly.
		player.getInventory().setItem(3, new ItemStack(Items.DIAMOND_SWORD));
		player.getInventory().setItem(8, new ItemStack(Items.GOLDEN_APPLE, 7));
		player.getEnderChestInventory().setItem(2, new ItemStack(Items.EMERALD, 12));
		PlayerVault.save(player);
		player.getInventory().clearContent();
		player.getInventory().setItem(0, new ItemStack(Items.DIRT, 64));
		player.getEnderChestInventory().clearContent();
		PlayerVault.restore(player);
		check(player.getInventory().getItem(3).is(Items.DIAMOND_SWORD) && player.getInventory().getItem(8).getCount() == 7
				&& player.getInventory().getItem(0).isEmpty() && player.getEnderChestInventory().getItem(2).getCount() == 12,
				"items come back exactly, and planet loot does not");
		check(!PlayerVault.has(server, player.getUUID()), "backup is removed after a restore");

		java.nio.file.Path dir = Files.createTempDirectory("incursion");
		Files.writeString(dir.resolve("c.properties"), "configVersion=3\nradiusChunks=3\nsky=planet\nenemyWorld=mirror\n");
		Config config = Config.load(dir.resolve("c.properties"));
		Files.writeString(dir.resolve("d.properties"), "configVersion=4\nenemyWorld=end\nradiusChunks=4\nskyRadiusChunks=6\n");
		Config hangingWorld = Config.load(dir.resolve("d.properties"));
		round = new Round(server, player, config, 30, Map.of());
		Files.writeString(dir.resolve("e.properties"), "configVersion=4\nplanetRadius=40\n");
		Config ownWorld = Config.load(dir.resolve("e.properties"));
		int[] parts = {0};
		helper.onEachTick(() -> {
			try {
				if (++waited > 3000) throw new IllegalStateException("INCURSION-FAIL stuck at step " + stage + ", " + round.status());
				if (!round.finished()) round.tick();
				if (own != null && !own.finished()) own.tick();
				switch (stage) {
					case 0 -> {
						if (!round.running()) return;
						Round.LOUD = false;
						// Player at chunk 63, so planet x = 1020 - 1008 = 12 and z = 1010 - 1008 = 2.
						BlockPos chest = new BlockPos(12, 64, 2);
						check(a.getBlockState(chest).is(Blocks.CHEST), "planet A has the chest");
						check(a.getBlockEntity(chest) instanceof net.minecraft.world.Container c && c.getItem(0).getCount() == 5,
								"the chest kept its diamonds");
						check(b.getBlockState(new BlockPos(-13, 64, 2)).is(Blocks.CHEST), "planet B is flipped");
						check(b.getBlockState(new BlockPos(-14, 64, 2)).toString().contains("facing=west"), "its blocks are flipped too");
						check(home.getBlockState(new BlockPos(1020, 2, 1010)).is(Blocks.CHEST), "the original is untouched");
						parts[0] = displays(a);
						check(parts[0] > 100 && parts[0] == round.skyParts(), "planet B is in A's sky with " + parts[0] + " parts");
						check(displays(b) > 100, "planet A is in B's sky");
						Round.LOUD = true;
						Round.run(server, "execute in minecraft:the_end positioned 0 64 0 run data get entity @e[type=minecraft:block_display,limit=1,sort=nearest,distance=0..]");
						Round.LOUD = false;
						stage = 1;
						waited = 0;
					}
					case 1 -> {
						if (waited < 60) return;
						for (int i = 0; i < 8; i++) round.strike(true, 14);
						stage = 2;
						waited = 0;
					}
					case 2 -> {
						if (waited < 200) return;
						check(displays(a) != parts[0] && displays(a) == round.skyParts(), "craters show in the sky: " + displays(a) + " parts now");
						IncursionMod.LOG.info("INCURSION-OK status: {}", round.status());
						Round.LOUD = true;
						for (int i = 0; i < 400 && round.running(); i++) {
							round.strike(true, 16);
							if (i % 3 == 0) round.tick();
							Round.LOUD = false;
						}
						stage = 3;
						waited = 0;
					}
					case 3 -> {
						if (!round.finished()) return;
						check(displays(a) == 0 && displays(b) == 0, "the sky is cleared after a win");
						check(a.getBlockState(new BlockPos(0, 60, 0)).isAir(), "the planets are cleared after a win");
						round = new Round(server, player, config, 30, Map.of());
						stage = 4;
						waited = 0;
					}
					case 4 -> {
						if (!round.running()) return;
						check(round.setSpeed(10), "the countdown can be sped up");
						stage = 5;
						waited = 0;
					}
					case 5 -> {
						if (round.running()) return;
						check(waited <= 62, "a 30 second round took " + waited + " ticks at 10x");
						Round.LOUD = true;
						stage = 6;
						waited = 0;
					}
					case 6 -> {
						if (!round.finished()) return;
						check(displays(a) == 0 && displays(b) == 0, "the sky is cleared after an impact");
						Round.LOUD = false;
						round = new Round(server, player, hangingWorld, 60, Map.of());
						started = System.nanoTime();
						stage = 7;
						waited = 0;
					}
					case 7 -> {
						if (!round.running()) return;
						IncursionMod.LOG.info("INCURSION-OK preparing the hanging world took {} ticks and {} ms", waited,
								(System.nanoTime() - started) / 1_000_000);
						parts[0] = round.hanging();
						check(parts[0] > 50_000, "a world hangs over planet A, made of " + parts[0] + " blocks");
						int light = 0, dark = 0;
						for (int y = 90; y < 180; y++) for (int z = -90; z < 90; z++) for (int x = -90; x < 90; x++) {
							var state = a.getBlockState(new BlockPos(x, y, z));
							if (state.is(Blocks.SHROOMLIGHT)) light++;
							if (state.is(Blocks.OBSIDIAN)) dark++;
						}
						check(light > 20 && dark > 2000, "with " + dark + " pillar blocks and " + light + " lights");
						round.strike(true, 24);
						stage = 8;
						waited = 0;
					}
					case 8 -> {
						if (waited < 30) return;
						started = System.nanoTime();
						round.testMove(a, 60);
						IncursionMod.LOG.info("INCURSION-OK lowering it by 24 blocks took {} ms", (System.nanoTime() - started) / 1_000_000);
						check(a.getBlockState(new BlockPos(0, 64 + 84 + 3, 0)).isAir(), "nothing is left where it was");
						check(Math.abs(round.hanging() - parts[0]) < parts[0] / 5, "it kept its shape: " + round.hanging() + " blocks");
						round.setSpeed(50);
						stage = 9;
						waited = 0;
					}
					case 9 -> {
						if (!round.finished()) return;
						int left = 0;
						for (int y = 60; y < 180; y += 3) for (int z = -90; z < 90; z += 3) for (int x = -90; x < 90; x += 3) {
							if (!a.getBlockState(new BlockPos(x, y, z)).isAir()) left++;
						}
						check(left == 0, "the hanging world is cleared afterwards");
						ground(server);
						player.setPos(2000.5, 61, 2000.5);
						own = new WorldRound(server, player, ownWorld, 200);
						started = System.nanoTime();
						stage = 10;
						waited = 0;
					}
					case 10 -> {
						if (!own.running()) return;
						Earth earth = own.earth();
						middle = earth.middle();
						IncursionMod.LOG.info("INCURSION-OK saving the world and building the Earth took {} ticks and {} ms, {} blocks", waited,
								(System.nanoTime() - started) / 1_000_000, earth.total());
						check(earth.total() > 150_000 && earth.coreLeft() == 27, "another Earth stands in the player's own world");
						check(WorldBackup.unfinished(server) != null, "the backup is noted on disk");
						checkLand(home, "the land under it is untouched");
						for (int i = 0; i < 3; i++) own.strike(true, 14);
						home.setBlock(new BlockPos(2000, earth.landing(), 2000), Blocks.GOLD_BLOCK.defaultBlockState(), 3);
						gold = earth.landing();
						stage = 11;
						waited = 0;
					}
					case 11 -> {
						if (waited < 150) return;
						check(own.earth().destroyedPercent() > 0.5, "blasting it counts: " + own.status());
						own.setSpeed(20);
						stage = 12;
						waited = 0;
					}
					case 12 -> {
						if (waited < 60) return;
						own.setSpeed(1);
						if (own.earth().isMoving() || waited < 80) return;
						int now = own.earth().middle();
						check(now < middle, "it sank by " + (middle - now) + " blocks");
						check(home.getBlockState(new BlockPos(2000, now, 2000)).is(Blocks.CRYING_OBSIDIAN), "the core moved with it");
						check(home.getBlockState(new BlockPos(2000, gold - (middle - now), 2000)).is(Blocks.GOLD_BLOCK), "so did a block built on it");
						checkLand(home, "the land is still untouched");
						for (int x = -1; x <= 1; x++) for (int y = -1; y <= 1; y++) for (int z = -1; z <= 1; z++) {
							home.setBlock(new BlockPos(2000 + x, now + y, 2000 + z), Blocks.AIR.defaultBlockState(), 3);
						}
						stage = 13;
						waited = 0;
					}
					case 13 -> {
						if (!own.finished()) return;
						check(sky(home) == 0, "after a win the planet is gone");
						checkLand(home, "and the land is as it was");
						check(WorldBackup.unfinished(server) == null, "the note is gone too");
						own = new WorldRound(server, player, ownWorld, 30);
						stage = 14;
						waited = 0;
					}
					case 14 -> {
						if (own.running()) own.setSpeed(20);
						if (own.running() || own.earth() == null || own.status().contains("building")) return;
						if (++pause < 100) return;
						int holes = 0;
						for (int x = -60; x < 60; x += 2) for (int z = -60; z < 60; z += 2) {
							if (home.getBlockState(new BlockPos(2000 + x, 58, 2000 + z)).isAir()) holes++;
						}
						check(holes > 50, "the impact tears up the land: " + holes + " holes");
						stage = 15;
						waited = 0;
					}
					case 15 -> {
						if (!own.finished()) return;
						check(sky(home) == 0, "after a loss the planet is gone");
						checkLand(home, "and the land is back, with the chest");
						own = new WorldRound(server, player, ownWorld, 200);
						stage = 16;
						waited = 0;
					}
					case 16 -> {
						if (!own.running()) return;
						home.setBlock(new BlockPos(2010, 60, 2010), Blocks.AIR.defaultBlockState(), 3);
						// Pretend the game crashed here and was opened again.
						WorldBackup left = WorldBackup.unfinished(server);
						check(left != null, "a crash leaves a backup");
						left.restoreEverything();
						check(sky(home) == 0, "after a crash the planet is gone");
						checkLand(home, "and the land is back");
						IncursionMod.LOG.info("INCURSION-ALL-PASSED");
						own = null;
						stage = 17;
						helper.succeed();
					}
					default -> { }
				}
			} catch (RuntimeException e) {
				IncursionMod.LOG.error("INCURSION-FAIL", e);
				throw e;
			} catch (Exception e) {
				throw new RuntimeException(e);
			}
		});
	}

	/** Flat land at y=60 with a filled chest, far from everything else. */
	private static void ground(MinecraftServer server) {
		Round.run(server, "execute in minecraft:overworld run forceload add 1872 1872 2127 2127");
		for (int x = 1872; x < 2128; x += 16) for (int z = 1872; z < 2128; z += 16) {
			Round.run(server, "fill " + x + " 40 " + z + " " + (x + 15) + " 60 " + (z + 15) + " minecraft:stone");
		}
		Round.run(server, "setblock 2003 61 2003 minecraft:chest{Items:[{Slot:0b,id:\"minecraft:diamond\",count:5}]}");
	}
	private static void checkLand(ServerLevel level, String what) {
		boolean chest = level.getBlockEntity(new BlockPos(2003, 61, 2003)) instanceof net.minecraft.world.Container c && c.getItem(0).getCount() == 5;
		int wrong = 0;
		for (int x = 1890; x < 2110; x++) for (int z = 1890; z < 2110; z++) for (int y = 45; y <= 60; y += 5) {
			if (!level.getBlockState(new BlockPos(x, y, z)).is(Blocks.STONE)) wrong++;
		}
		check(chest && wrong == 0, what + (wrong > 0 ? " (" + wrong + " wrong blocks)" : ""));
	}
	private static int sky(ServerLevel level) {
		int n = 0;
		for (int y = 62; y < 256; y++) for (int x = 1940; x < 2060; x++) for (int z = 1940; z < 2060; z++) {
			if (!level.getBlockState(new BlockPos(x, y, z)).isAir()) n++;
		}
		return n;
	}

	private static int displays(ServerLevel level) {
		int n = 0;
		for (var entity : level.getAllEntities()) {
			if (entity instanceof net.minecraft.world.entity.Display.BlockDisplay && entity.isAlive()) n++;
		}
		return n;
	}
}
