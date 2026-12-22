package dev.incursion;

import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;

/** Starts a real round in the real game and takes pictures of it. */
@SuppressWarnings("UnstableApiUsage")
public final class LookTest implements FabricClientGameTest {
	@Override
	public void runTest(ClientGameTestContext context) {
		context.runOnClient(client -> {
			client.options.renderDistance().set(12);
			client.options.cloudStatus().set(net.minecraft.client.CloudStatus.FANCY);
		});
		try (TestSingleplayerContext world = context.worldBuilder().setUseConsistentSettings(false).create()) {
			context.waitTicks(200);
			var server = world.getServer();
			server.runCommand("gamemode creative @a");
			server.runCommand("execute as @p at @s run incursion start 600");
			for (int i = 0; i < 120 && !server.computeOnServer(s -> IncursionMod.isRunning()); i++) context.waitTicks(20);
			context.waitTicks(60);
			context.takeScreenshot("1-title");
			context.waitTicks(200);
			look(context, server, "2-start", "-48 ~ 0", "-90 -22");
			look(context, server, "3-up", "0 ~ 20", "-60 -38");
			look(context, server, "4-away", "-80 ~ 10", "-90 -12");
			server.runCommand("incursion speed 50");
			context.waitTicks(200);
			server.runCommand("incursion speed 1");
			context.waitTicks(80);
			look(context, server, "5-close", "-48 ~ 0", "-90 -22");
			server.runCommand("execute as @p run incursion visit b");
			context.waitTicks(200);
			look(context, server, "6-end-side", "48 ~ 0", "90 -12");
		}
	}

	private static void look(ClientGameTestContext context, net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext server,
			String name, String where, String facing) {
		server.runCommand("execute as @p at @s run tp @s " + where.replace("~", "100") + " " + facing);
		server.runCommand("execute as @p at @s run spreadplayers ~ ~ 0 1 under 90 false @s");
		server.runCommand("execute as @p at @s run tp @s ~ ~8 ~ " + facing);
		server.runCommand("execute as @p run gamemode spectator");
		context.waitTicks(60);
		context.takeScreenshot(name);
	}
}
