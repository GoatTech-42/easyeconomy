package dev.easyeconomy.admin;

import net.minecraft.commands.arguments.MessageArgument;
import com.mojang.brigadier.builder.ArgumentBuilder;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import dev.easyeconomy.EasyEconomyMod;
import dev.easyeconomy.config.ConfigManager;
import dev.easyeconomy.currency.CurrencyItems;
import dev.easyeconomy.shop.ShopConfig;
import dev.easyeconomy.shop.ShopGroups;
import dev.easyeconomy.util.ItemNames;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

// /easyeconomy group ...: author item groups in game. Operator only; the
// caller attaches the permission. Every change goes through the same path
// as the shop config gui: fold the live shop, edit the groups, expand,
// validate with ShopRules, save atomically, reload live.
public final class GroupCommands {
	private GroupCommands() {
	}

	public static ArgumentBuilder<CommandSourceStack, ?> node(java.util.function.Predicate<CommandSourceStack> permission) {
		LiteralArgumentBuilder<CommandSourceStack> group = Commands.literal("group").requires(permission);
		group.then(Commands.literal("list").executes(ctx -> list(ctx.getSource())));
		group.then(Commands.literal("create")
				.then(Commands.argument("name", MessageArgument.message())
						.executes(ctx -> create(ctx.getSource(), nameOf(ctx)))));
		group.then(Commands.literal("add")
				.then(Commands.argument("name", MessageArgument.message())
						.executes(ctx -> edit(ctx.getSource(), nameOf(ctx), true))));
		group.then(Commands.literal("remove")
				.then(Commands.argument("name", MessageArgument.message())
						.executes(ctx -> edit(ctx.getSource(), nameOf(ctx), false))));
		group.then(Commands.literal("delete")
				.then(Commands.argument("name", MessageArgument.message())
						.executes(ctx -> delete(ctx.getSource(), nameOf(ctx), false))));
		group.then(Commands.literal("forcedelete")
				.then(Commands.argument("name", MessageArgument.message())
						.executes(ctx -> delete(ctx.getSource(), nameOf(ctx), true))));
		return group;
	}

	// the name is the rest of the line, so group names can have spaces
	private static String nameOf(com.mojang.brigadier.context.CommandContext<CommandSourceStack> ctx)
			throws com.mojang.brigadier.exceptions.CommandSyntaxException {
		return MessageArgument.getMessage(ctx, "name").getString().strip();
	}

	private static int list(CommandSourceStack source) {
		ShopConfig raw = ShopGroups.collapse(EasyEconomyMod.shop().config());
		if (raw.groups == null || raw.groups.isEmpty()) {
			source.sendSuccess(() -> Component.literal("no item groups yet. /easyeconomy group create <name> makes one from your inventory."), false);
			return 1;
		}
		for (var g : raw.groups.entrySet()) {
			List<String> names = new ArrayList<>();
			for (String id : g.getValue()) {
				names.add(ItemNames.pretty(id));
			}
			String line = g.getKey() + " (" + names.size() + "): " + String.join(", ", names);
			source.sendSuccess(() -> Component.literal(line), false);
		}
		return 1;
	}

	private static int create(CommandSourceStack source, String name) {
		ServerPlayer player = player(source);
		if (player == null) {
			return 0;
		}
		Set<String> ids = new LinkedHashSet<>();
		var inv = player.getInventory();
		for (int i = 0; i < inv.getContainerSize(); i++) {
			ItemStack stack = inv.getItem(i);
			if (stack.isEmpty() || CurrencyItems.denominationOf(stack) > 0) {
				continue;
			}
			var id = BuiltInRegistries.ITEM.getKey(stack.getItem());
			if (id != null) {
				ids.add(id.toString());
			}
		}
		ShopConfig raw = ShopGroups.collapse(EasyEconomyMod.shop().config());
		String error = ShopGroups.create(raw, name, new ArrayList<>(ids));
		return finish(player, raw, error, "Group \"" + name + "\" created with " + ids.size() + " items");
	}

	private static int edit(CommandSourceStack source, String name, boolean add) {
		ServerPlayer player = player(source);
		if (player == null) {
			return 0;
		}
		ItemStack held = player.getMainHandItem();
		if (held.isEmpty() || CurrencyItems.denominationOf(held) > 0) {
			source.sendFailure(Component.literal("hold the item to " + (add ? "add" : "remove") + " (not a currency item)"));
			return 0;
		}
		String id = BuiltInRegistries.ITEM.getKey(held.getItem()).toString();
		ShopConfig raw = ShopGroups.collapse(EasyEconomyMod.shop().config());
		String error = add ? ShopGroups.addItem(raw, name, id) : ShopGroups.removeItem(raw, name, id);
		String pretty = ItemNames.pretty(id);
		return finish(player, raw, error, pretty + (add ? " added to group \"" : " removed from group \"") + name + "\"");
	}

	private static int delete(CommandSourceStack source, String name, boolean force) {
		ServerPlayer player = player(source);
		if (player == null) {
			return 0;
		}
		ShopConfig raw = ShopGroups.collapse(EasyEconomyMod.shop().config());
		String error = ShopGroups.delete(raw, name, force);
		return finish(player, raw, error, "Group \"" + name + "\" deleted");
	}

	private static ServerPlayer player(CommandSourceStack source) {
		try {
			return source.getPlayerOrException();
		} catch (com.mojang.brigadier.exceptions.CommandSyntaxException e) {
			source.sendFailure(Component.literal("run this as a player"));
			return null;
		}
	}

	private static int finish(ServerPlayer player, ShopConfig raw, String error, String summary) {
		if (error != null) {
			player.sendSystemMessage(Component.literal("Not applied: " + error));
			return 0;
		}
		ShopGroups.expand(raw);
		return ShopAdminGui.apply(player, raw, summary) ? 1 : 0;
	}
}
