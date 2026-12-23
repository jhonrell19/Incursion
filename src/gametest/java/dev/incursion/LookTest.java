package dev.incursion;

import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;

/** Starts a real round in a real single-player world and takes pictures of it. */
@SuppressWarnings("UnstableApiUsage")
public final class LookTest implements FabricClientGameTest {
	@Override
	public void runTest(ClientGameTestContext context) {
		context.runOnClient(client -> client.options.renderDistance().set(14));
		try (TestSingleplayerContext world = context.worldBuilder().setUseConsistentSettings(false).create()) {
			context.waitTicks(100);
			var server = world.getServer();
			server.runCommand("gamemode creative @a");
			server.runCommand("execute as @p at @s run locate biome minecraft:plains");
			server.runCommand("execute as @p at @s run incursion start 600");
			for (int i = 0; i < 200 && !server.computeOnServer(s -> IncursionMod.isRunning()); i++) context.waitTicks(20);
			context.waitTicks(140);
			look(context, server, "1-above", "a", "~ ~14 ~", "-90 -38");
			look(context, server, "2-sunset", "a", "~70 ~22 ~", "90 -18");
			look(context, server, "3-far", "a", "~-118 ~46 ~30", "-104 -12");
			look(context, server, "4-on-top", "b", "~-20 ~14 ~", "-90 24");
			look(context, server, "5-inside", "b", "~-40 ~-92 ~30", "-125 12");
			server.runCommand("execute as @p run incursion strike b 26");
			server.runCommand("execute as @p run incursion strike b 26");
			server.runCommand("execute as @p run incursion strike b 26");
			server.runCommand("incursion speed 50");
			context.waitTicks(215);
			server.runCommand("incursion speed 1");
			context.waitTicks(100);
			look(context, server, "6-close", "a", "~40 ~16 ~", "90 -14");
		}
	}

	private static void look(ClientGameTestContext context, TestServerContext server, String name, String planet, String where, String facing) {
		server.runCommand("gamemode spectator @a");
		server.runCommand("execute as @p at @s run incursion visit " + planet);
		server.runCommand("execute as @p at @s run tp @s " + where + " " + facing);
		context.waitTicks(80);
		context.takeScreenshot(name);
	}
}
