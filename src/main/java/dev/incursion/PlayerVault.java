package dev.incursion;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;
import net.minecraft.nbt.NbtOps;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.RegistryOps;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.Container;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.storage.LevelResource;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * Saves each player's items, ender chest, XP and position before a round and puts them back after.
 * Backups are files in the world folder, so they survive a crash, and nothing can be duplicated
 * by carrying it home from a planet.
 */
final class PlayerVault {
	private PlayerVault() {}

	private static Path file(MinecraftServer server, UUID player) {
		return server.getWorldPath(LevelResource.ROOT).resolve("incursion").resolve(player + ".nbt");
	}

	static boolean has(MinecraftServer server, UUID player) {
		return Files.exists(file(server, player));
	}

	static void discard(MinecraftServer server, UUID player) throws IOException {
		Files.deleteIfExists(file(server, player));
	}

	static void save(ServerPlayer player) throws IOException {
		MinecraftServer server = player.level().getServer();
		player.closeContainer();
		CompoundTag tag = new CompoundTag();
		tag.put("inventory", write(server, player.getInventory()));
		tag.put("enderChest", write(server, player.getEnderChestInventory()));
		tag.putInt("xpLevel", player.experienceLevel);
		tag.putInt("xpPoints", Math.round(player.experienceProgress * player.getXpNeededForNextLevel()));
		tag.putString("dimension", player.level().dimension().identifier().toString());
		tag.putDouble("x", player.getX());
		tag.putDouble("y", player.getY());
		tag.putDouble("z", player.getZ());
		tag.putDouble("yaw", player.getYRot());
		tag.putDouble("pitch", player.getXRot());

		Path file = file(server, player.getUUID());
		Path temp = file.resolveSibling(file.getFileName() + ".tmp");
		Files.createDirectories(file.getParent());
		NbtIo.writeCompressed(tag, temp);
		Files.move(temp, file, StandardCopyOption.REPLACE_EXISTING);
	}

	static void restore(ServerPlayer player) throws IOException {
		MinecraftServer server = player.level().getServer();
		Path file = file(server, player.getUUID());
		if (!Files.exists(file)) return;
		CompoundTag tag = NbtIo.readCompressed(file, NbtAccounter.unlimitedHeap());
		// Read everything first, so a broken backup never leaves a player with empty pockets.
		List<ItemStack> inventory = read(server, tag.get("inventory"));
		List<ItemStack> enderChest = read(server, tag.get("enderChest"));

		player.closeContainer();
		fill(player.getInventory(), inventory);
		fill(player.getEnderChestInventory(), enderChest);
		player.setExperienceLevels(tag.getIntOr("xpLevel", 0));
		player.setExperiencePoints(tag.getIntOr("xpPoints", 0));
		player.setHealth(player.getMaxHealth());
		player.clearFire();
		player.fallDistance = 0;
		Round.teleport(player, tag.getStringOr("dimension", "minecraft:overworld"),
				tag.getDoubleOr("x", 0), tag.getDoubleOr("y", 80), tag.getDoubleOr("z", 0),
				tag.getDoubleOr("yaw", 0), tag.getDoubleOr("pitch", 0));
		// Save the restored player before the backup goes away.
		server.getPlayerList().saveAll();
		Files.delete(file);
	}

	private static Tag write(MinecraftServer server, Container container) {
		List<ItemStack> items = new ArrayList<>();
		for (int i = 0; i < container.getContainerSize(); i++) items.add(container.getItem(i));
		return ItemStack.OPTIONAL_CODEC.listOf().encodeStart(ops(server), items).getOrThrow();
	}
	private static List<ItemStack> read(MinecraftServer server, Tag tag) {
		return ItemStack.OPTIONAL_CODEC.listOf().parse(ops(server), tag).getOrThrow();
	}
	private static void fill(Container container, List<ItemStack> items) {
		container.clearContent();
		for (int i = 0; i < Math.min(items.size(), container.getContainerSize()); i++) {
			container.setItem(i, items.get(i));
		}
	}
	private static RegistryOps<Tag> ops(MinecraftServer server) {
		return server.registryAccess().createSerializationContext(NbtOps.INSTANCE);
	}
}
