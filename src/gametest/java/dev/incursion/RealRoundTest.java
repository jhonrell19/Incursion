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

	private static void check(boolean ok, String what) {
		if (!ok) throw new IllegalStateException("INCURSION-FAIL " + what);
		IncursionMod.LOG.info("INCURSION-OK {}", what);
	}

	@GameTest(maxTicks = 6000)
	public void wholeRounds(GameTestHelper helper) throws Exception {
		ServerLevel home = helper.getLevel();
		MinecraftServer server = home.getServer();
		ServerLevel a = server.getLevel(Round.PLANET_A), b = server.getLevel(Round.PLANET_B);
		IncursionMod.LOG.info("INCURSION-DIMS loaded {} registered {} preset {}", server.levelKeys(),
				server.registryAccess().lookupOrThrow(net.minecraft.core.registries.Registries.LEVEL_STEM).listElementIds().toList(),
				server.getResourceManager().getResourceStack(net.minecraft.resources.Identifier.withDefaultNamespace("worldgen/world_preset/flat.json"))
						.stream().map(r -> r.sourcePackId()).toList());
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

		Config config = Config.load(Files.createTempDirectory("incursion").resolve("c.properties"));
		round = new Round(server, player, config, 30, Map.of());
		int[] parts = {0};
		helper.onEachTick(() -> {
			try {
				if (++waited > 3000) throw new IllegalStateException("INCURSION-FAIL stuck at step " + stage + ", " + round.status());
				if (!round.finished()) round.tick();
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
						Round.run(server, "execute in incursion:planet_a positioned 0 64 0 run data get entity @e[type=minecraft:block_display,limit=1,sort=nearest,distance=0..]");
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
						IncursionMod.LOG.info("INCURSION-ALL-PASSED");
						stage = 7;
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

	private static int displays(ServerLevel level) {
		int n = 0;
		for (var entity : level.getAllEntities()) {
			if (entity instanceof net.minecraft.world.entity.Display.BlockDisplay && entity.isAlive()) n++;
		}
		return n;
	}
}
