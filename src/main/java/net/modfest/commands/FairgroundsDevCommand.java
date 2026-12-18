package net.modfest.commands;

import com.mojang.brigadier.CommandDispatcher;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.commands.CommandPermissionLevels;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.Component;
import net.modfest.Fairgrounds;
import net.modfest.platform.data.SubmissionData;
import net.modfest.platform.data.UserData;

import java.util.Map;
import java.util.UUID;

import static net.minecraft.commands.Commands.literal;

public class FairgroundsDevCommand {
	public static void register(CommandDispatcher<CommandSourceStack> dispatcher) {
		if (!FabricLoader.getInstance().isDevelopmentEnvironment()) return;

		dispatcher.register(
		  literal("fairgrounds-dev")
			.requires(Commands.hasPermission(CommandPermissionLevels.LEVEL_ADMINS))
			.then(literal("dump")
			  .then(literal("users")
				.executes(context -> {
					CommandSourceStack source = context.getSource();

					Map<UUID, UserData> users = Fairgrounds.platformData().getUsers();
					if (users.isEmpty()) {
						source.sendSystemMessage(Component.literal("No users"));
					} else {
						users.forEach((uuid, user) -> {
							source.sendSystemMessage(Component.literal(uuid + ": " + user));
						});
					}

					return 0;
				})
			  ).then(literal("submissions")
				.executes(context -> {
					CommandSourceStack source = context.getSource();

					Map<String, SubmissionData> submissions = Fairgrounds.platformData().getSubmissions();
					if (submissions.isEmpty()) {
						source.sendSystemMessage(Component.literal("No submissions"));
					} else {
						submissions.forEach((id, submission) -> {
							source.sendSystemMessage(Component.literal(id + ": " + submission));
						});
					}

					return 0;
				})
			  )
			)
		);
	}
}
