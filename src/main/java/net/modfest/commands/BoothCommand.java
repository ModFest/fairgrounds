package net.modfest.commands;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import com.mojang.brigadier.exceptions.DynamicCommandExceptionType;
import com.mojang.brigadier.exceptions.SimpleCommandExceptionType;
import net.fabricmc.fabric.api.permission.v1.PermissionContext;
import net.fabricmc.fabric.api.permission.v1.PermissionPredicates;
import net.minecraft.ChatFormatting;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.arguments.ResourceArgument;
import net.minecraft.commands.arguments.coordinates.BlockPosArgument;
import net.minecraft.commands.arguments.coordinates.ColumnPosArgument;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.HoverEvent;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.server.level.ColumnPos;
import net.modfest.Fairgrounds;
import net.modfest.commands.arguments.BoothStatusArgument;
import net.modfest.commands.arguments.SubmissionArgument;
import net.modfest.commands.arguments.WarpDirectionArgument;
import net.modfest.platform.data.BoothData;
import net.modfest.platform.data.BoothStatus;
import net.modfest.platform.data.SubmissionData;
import net.modfest.platform.data.UserData;
import net.modfest.platform.data.WarpCoordinates;
import net.modfest.platform.data.WarpCoordinates.Direction;
import net.modfest.platform.data.api.ApiConnectionException;
import net.modfest.util.Exceptions;
import net.modfest.util.Text;

import java.util.concurrent.CompletableFuture;

import static net.minecraft.commands.Commands.argument;
import static net.minecraft.commands.Commands.literal;
import static net.modfest.commands.FairgroundsCommands.ASYNC_PREFIX;

public class BoothCommand {
	private static final SimpleCommandExceptionType ERROR_NOT_PLAYER = new SimpleCommandExceptionType(Component.translatable("command.fairgrounds.booth.error.not_a_player"));
	private static final SimpleCommandExceptionType ERROR_UNKNOWN_USER = new SimpleCommandExceptionType(Component.translatable("command.fairgrounds.booth.error.unknown_user"));
	private static final DynamicCommandExceptionType ERROR_INVALID_ITEM = new DynamicCommandExceptionType(value -> Component.translatable("command.fairgrounds.booth.error.invalid_item", value));
	public static final Component UNKNOWN_ERROR = Component.translatable("command.fairgrounds.unknown_error");
	public static final Component DATA_PAD = Component.translatable("command.fairgrounds.booth.data.pad");
	public static final Component NULL = Component.translatable("command.fairgrounds.booth.data.null");

	public static void register(CommandDispatcher<CommandSourceStack> dispatcher) {
		dispatcher.register(
		  literal("booth")
			.requires(PermissionPredicates.custom(context -> context.type() == PermissionContext.Type.PLAYER, false))
			.then(literal("data")
			  .then(argument("submission", SubmissionArgument.submission())
				.executes(context -> {
					CommandSourceStack source = context.getSource();
					SubmissionData submission = SubmissionArgument.getSubmission(context, "submission");
					return getData(source, submission);
				})
			  )
			).then(literal("marker")
			  .then(argument("submission", SubmissionArgument.submission())
				.then(argument("pos", ColumnPosArgument.columnPos())
				  .executes(context -> {
					  CommandSourceStack source = context.getSource();
					  SubmissionData submission = SubmissionArgument.getSubmission(context, "submission");
					  ColumnPos pos = ColumnPosArgument.getColumnPos(context, "pos");
					  return setMarker(source, submission, pos);
				  })
				)
			  )
			).then(literal("warp")
			  .then(argument("submission", SubmissionArgument.submission())
				.then(argument("pos", BlockPosArgument.blockPos())
				  .then(argument("direction", WarpDirectionArgument.warpDirection())
					.executes(context -> {
						CommandSourceStack source = context.getSource();
						SubmissionData submission = SubmissionArgument.getSubmission(context, "submission");
						BlockPos pos = BlockPosArgument.getBlockPos(context, "pos");
						Direction direction = WarpDirectionArgument.getWarpDirection(context, "direction");
						return setWarp(source, submission, pos, direction);
					})
				  )
				)
			  )
			).then(literal("icon")
			  .then(argument("submission", SubmissionArgument.submission())
				.then(argument("item", ResourceArgument.resource(Registries.ITEM))
				  .executes(context -> {
					  CommandSourceStack source = context.getSource();
					  SubmissionData submission = SubmissionArgument.getSubmission(context, "submission");
					  String icon = ResourceArgument.getResource(context, "item", Registries.ITEM).key().identifier().toString();
					  return setIcon(source, submission, icon);
				  })
				)
			  )
			).then(literal("status")
			  .then(argument("submission", SubmissionArgument.submission())
				.then(argument("status", BoothStatusArgument.boothStatus())
				  .executes(context -> {
					  CommandSourceStack source = context.getSource();
					  SubmissionData submission = SubmissionArgument.getSubmission(context, "submission");
					  BoothStatus status = BoothStatusArgument.getBoothStatus(context, "status");
					  return setStatus(source, submission, status);
				  })
				)
			  )
			)
		);
	}

	private static int getData(CommandSourceStack source, SubmissionData submission) {
		String modId = submission.modId();
		MutableComponent text = Text.compound(
		  Component.translatable("command.fairgrounds.booth.data.title"),
		  DATA_PAD, Component.translatable("command.fairgrounds.booth.data.sub_id", submission.id()),
		  DATA_PAD, Component.translatable("command.fairgrounds.booth.data.name", submission.name()),
		  DATA_PAD, Component.translatable("command.fairgrounds.booth.data.mod_id", modId != null ? modId : NULL)
		);

		BoothData boothData = submission.boothData();
		if (boothData != null) {
			ColumnPos marker = boothData.markerPos();
			WarpCoordinates warp = boothData.warp();
			String icon = boothData.itemIcon();
			BoothStatus status = boothData.status();

			Component warpText = warp != null ? Component
			  .translatable("command.fairgrounds.booth.warp.pos", warp.x(), warp.y(), warp.z(), warp.direction().getComponent())
			  .withStyle(
				s -> s.withColor(ChatFormatting.GREEN)
				  .withClickEvent(new ClickEvent.SuggestCommand("/tp @s %d %d %d %d 0".formatted(warp.x(), warp.y(), warp.z(), warp.direction().yaw())))
				  .withHoverEvent(new HoverEvent.ShowText(Component.translatable("chat.coordinates.tooltip")))
			  ) : NULL;

			Text.append(text,
			  DATA_PAD, Component.translatable("command.fairgrounds.booth.data.marker", marker != null ? Component.literal(marker.toString()) : NULL),
			  DATA_PAD, Component.translatable("command.fairgrounds.booth.data.warp", warpText),
			  DATA_PAD, Component.translatable("command.fairgrounds.booth.data.icon", icon != null ? Component.literal(icon) : NULL),
			  DATA_PAD, Component.translatable("command.fairgrounds.booth.data.status", status != null ? status.getComponent() : NULL)
			);
		} else {
			Text.append(text, DATA_PAD, Component.translatable("command.fairgrounds.booth.data.no_booth"));
		}

		source.sendSuccess(() -> text, false);
		return 0;
	}

	private static int setMarker(CommandSourceStack source, SubmissionData submission, ColumnPos pos) throws CommandSyntaxException {
		FairgroundsCommands.sendTemporaryMessage(source, Text.compound(ASYNC_PREFIX, Component.translatable("command.fairgrounds.booth.updating")));

		UserData user = getUser(source);
		updateData(user, submission.id(), new BoothData(pos, null, null, null))
		  .thenAccept(data -> {
			  Fairgrounds.platformData().updateSubmission(data);

			  source.sendSuccess(() -> Component.translatable("command.fairgrounds.booth.marker.updated", pos.x(), pos.z()), false);
		  }).exceptionallyCompose(throwable -> {
			  source.sendFailure(failureMessage("command.fairgrounds.booth.marker.error", throwable));

			  Fairgrounds.LOGGER.error("Failed to update booth data for {}", submission.id(), throwable);

			  return CompletableFuture.failedStage(throwable);
		  });

		return 0;
	}

	private static int setWarp(CommandSourceStack source, SubmissionData submission, BlockPos pos, Direction direction) throws CommandSyntaxException {
		FairgroundsCommands.sendTemporaryMessage(source, Text.compound(ASYNC_PREFIX, Component.translatable("command.fairgrounds.booth.updating")));

		UserData user = getUser(source);
		updateData(user, submission.id(), new BoothData(null, new WarpCoordinates(pos, direction), null, null))
		  .thenAccept(data -> {
			  Fairgrounds.platformData().updateSubmission(data);

			  Component posText = Component
				.translatable("command.fairgrounds.booth.warp.pos", pos.getX(), pos.getY(), pos.getZ(), direction.getComponent())
				.withStyle(
				  s -> s.withColor(ChatFormatting.GREEN)
					.withClickEvent(new ClickEvent.SuggestCommand("/tp @s %d %d %d %d 0".formatted(pos.getX(), pos.getY(), pos.getZ(), direction.yaw())))
					.withHoverEvent(new HoverEvent.ShowText(Component.translatable("chat.coordinates.tooltip")))
				);

			  source.sendSuccess(() -> Component.translatable("command.fairgrounds.booth.warp.updated", posText), false);
		  }).exceptionallyCompose(throwable -> {
			  source.sendFailure(failureMessage("command.fairgrounds.booth.warp.error", throwable));

			  Fairgrounds.LOGGER.error("Failed to update booth data for {}", submission.id(), throwable);

			  return CompletableFuture.failedStage(throwable);
		  });

		return 0;
	}

	private static int setIcon(CommandSourceStack source, SubmissionData submission, String icon) throws CommandSyntaxException {
		FairgroundsCommands.sendTemporaryMessage(source, Text.compound(ASYNC_PREFIX, Component.translatable("command.fairgrounds.booth.updating")));

		UserData user = getUser(source);

		updateData(user, submission.id(), new BoothData(null, null, icon, null))
		  .thenAccept(data -> {
			Fairgrounds.platformData().updateSubmission(data);

			source.sendSuccess(() -> Component.translatable("command.fairgrounds.booth.icon.updated", icon), false);
		  }).exceptionallyCompose(throwable -> {
			  source.sendFailure(failureMessage("command.fairgrounds.booth.icon.error", throwable));

			  Fairgrounds.LOGGER.error("Failed to update booth data for {}", submission.id(), throwable);

			  return CompletableFuture.failedStage(throwable);
		  });

		return 0;
	}

	private static int setStatus(CommandSourceStack source, SubmissionData submission, BoothStatus status) throws CommandSyntaxException {
		FairgroundsCommands.sendTemporaryMessage(source, Text.compound(ASYNC_PREFIX, Component.translatable("command.fairgrounds.booth.updating")));

		UserData user = getUser(source);

		updateData(user, submission.id(), new BoothData(null, null, null, status))
		  .thenAccept(data -> {
			  Fairgrounds.platformData().updateSubmission(data);

			  source.sendSuccess(() -> Component.translatable("command.fairgrounds.booth.status.updated", status.getComponent()), false);
		  }).exceptionallyCompose(throwable -> {
			  throwable = Exceptions.cleanup(throwable.getCause());
			  source.sendFailure(failureMessage("command.fairgrounds.booth.status.error", throwable));

			  Fairgrounds.LOGGER.error("Failed to update booth data for {}", submission.id(), throwable);

			  return CompletableFuture.failedStage(throwable);
		  });

		return 0;
	}

	private static UserData getUser(CommandSourceStack source) throws CommandSyntaxException {
		if (!source.isPlayer()) throw ERROR_NOT_PLAYER.create();

		//noinspection DataFlowIssue
		UserData user = Fairgrounds.platformData().getUser(source.getPlayer().getUUID());
		if (user == null) {
			throw ERROR_UNKNOWN_USER.create();
		}

		return user;
	}

	private static CompletableFuture<SubmissionData> updateData(UserData user, String submissionId, BoothData boothData) {
		return Fairgrounds.platformData().api().patchBoothData(user.id(), submissionId, boothData);
	}

	private static Component failureMessage(String key, Throwable throwable) {
		throwable = Exceptions.cleanup(throwable.getCause());
		return Component.translatable(key, throwable instanceof ApiConnectionException ? throwable.getMessage() : UNKNOWN_ERROR);
	}
}
