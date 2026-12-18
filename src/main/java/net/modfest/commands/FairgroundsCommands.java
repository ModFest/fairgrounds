package net.modfest.commands;

import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.TextColor;
import net.minecraft.server.level.ServerPlayer;
import net.modfest.commands.arguments.BoothStatusArgument;
import net.modfest.commands.arguments.SubmissionArgument;
import net.modfest.commands.arguments.WarpDirectionArgument;

import static net.modfest.Fairgrounds.id;

public class FairgroundsCommands {
	public static final Component ASYNC_PREFIX = Component.translatable("command.fairgrounds.prefix.async").withColor(TextColor.GRAY);

	public static void init() {
		Registry.register(BuiltInRegistries.COMMAND_ARGUMENT_TYPE, id("submission"), SubmissionArgument.TYPE);
		Registry.register(BuiltInRegistries.COMMAND_ARGUMENT_TYPE, id("booth", "status"), BoothStatusArgument.TYPE);
		Registry.register(BuiltInRegistries.COMMAND_ARGUMENT_TYPE, id("boot", "warp", "direction"), WarpDirectionArgument.TYPE);

		CommandRegistrationCallback.EVENT.register((dispatcher, buildContext, selection) -> {
			FairgroundsCommand.register(dispatcher);
			BoothCommand.register(dispatcher);
			FairgroundsDevCommand.register(dispatcher);
		});
	}

	public static void sendTemporaryMessage(CommandSourceStack source, Component message) {
		if (!source.isSilent()) {
			ServerPlayer player = source.getPlayer();
			if (player != null) {
				player.sendSystemMessage(message, true);
			} else {
				source.sendSystemMessage(message);
			}
		}
	}
}
