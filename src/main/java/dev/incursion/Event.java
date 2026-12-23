package dev.incursion;

import net.minecraft.server.level.ServerPlayer;

import java.util.UUID;

/** An incursion that is running, in either mode. */
interface Event {
	void tick() throws Exception;
	boolean finished();
	/** Whether the countdown is running. */
	boolean running();
	boolean hasPlayer(UUID id);
	/** Ends right away and puts everything back. */
	void stopNow();
	boolean strike(boolean planetB, int radius);
	boolean setSpeed(int speed);
	boolean visit(ServerPlayer player, boolean planetB);
	String status();
	void tell(String text);
}
