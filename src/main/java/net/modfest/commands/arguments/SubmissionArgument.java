package net.modfest.commands.arguments;

import com.mojang.brigadier.StringReader;
import com.mojang.brigadier.arguments.ArgumentType;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import com.mojang.brigadier.exceptions.DynamicCommandExceptionType;
import com.mojang.brigadier.suggestion.Suggestions;
import com.mojang.brigadier.suggestion.SuggestionsBuilder;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.arguments.SerializableArgument;
import net.minecraft.commands.suggestions.SuggestionContext;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.permissions.Permissions;
import net.modfest.Fairgrounds;
import net.modfest.mixin.accessor.CommandSourceStackAccessor;
import net.modfest.mixin.accessor.ServerPlayerAccessor;
import net.modfest.platform.data.SubmissionData;

import java.util.Arrays;
import java.util.Collection;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;

public class SubmissionArgument implements SerializableArgument.ContextFree<String> {
	public static final SubmissionArgument INSTANCE = new SubmissionArgument();
	public static final SerializableArgument.Type<SubmissionArgument> TYPE = SerializableArgument.singletonType(INSTANCE);

	private static final DynamicCommandExceptionType ERROR_NOT_FOUND = new DynamicCommandExceptionType(name -> Component.translatable("argument.fairgrounds.submission.not_found", name));
	private static final Collection<String> EXAMPLES = Arrays.asList("glowcase", "fairgrounds", "fabric-api");

	public static ArgumentType<String> submission() {
		return INSTANCE.toBrigadier();
	}

	@Override
	public String parse(StringReader reader) {
		return reader.readUnquotedString();
	}

	@Override
	public Type<SubmissionArgument> type() {
		return TYPE;
	}

	public static SubmissionData getSubmission(CommandContext<CommandSourceStack> context, String name) throws CommandSyntaxException {
		String submissionName = context.getArgument(name, String.class);

		return getSubmission(submissionName, getSubmissions(context.getSource()));
	}

	private static SubmissionData getSubmission(String submissionName, Collection<SubmissionData> submissions) throws CommandSyntaxException {
		if (submissions.isEmpty()) throw ERROR_NOT_FOUND.create(submissionName);

		SubmissionData submission = Fairgrounds.platformData().getSubmission(submissionName);
		if (submission == null || !submissions.contains(submission)) throw ERROR_NOT_FOUND.create(submissionName);

		return submission;
	}

	@Override
	public CompletableFuture<Suggestions> listSuggestions(CommandContext<? extends SuggestionContext> context, SuggestionsBuilder builder) {
		SuggestionContext source = context.getSource();
		//noinspection resource
		if (source.server() != null) {
			return SuggestionContext.suggest(getSubmissions(source).stream().map(SubmissionData::id), builder);
		}

		return source.customSuggestion(context);
	}

	@Override
	public Collection<String> getExamples() {
		return EXAMPLES;
	}

	private static Collection<SubmissionData> getSubmissions(CommandSourceStack sourceStack) {
		// Isn't a player, better to deny it
		if (!sourceStack.isPlayer()) return List.of();

		ServerPlayer player = sourceStack.getPlayer();
		assert player != null;

		if (!Objects.equals(((CommandSourceStackAccessor) sourceStack).getSource(), ((ServerPlayerAccessor) player).getCommandSource())) {
			// nope, not happening
			return List.of();
		}

		if (sourceStack.permissions().hasPermission(Permissions.COMMANDS_ADMIN)) {
			return Fairgrounds.platformData().getSubmissions().values();
		}

		var user = Fairgrounds.platformData().getUser(player.getUUID());
		if (user == null) return List.of();
		return user.submissions();
	}

	private static Collection<SubmissionData> getSubmissions(SuggestionContext context) {
		if (!(context.entity() instanceof ServerPlayer player)) return List.of();

		if (context.permissions().hasPermission(Permissions.COMMANDS_ADMIN)) {
			return Fairgrounds.platformData().getSubmissions().values();
		}

		var user = Fairgrounds.platformData().getUser(player.getUUID());
		if (user == null) return List.of();
		return user.submissions();

	}
}
