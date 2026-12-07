package net.modfest.commands.arguments;

import com.mojang.brigadier.context.CommandContext;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.arguments.StringRepresentableArgument;
import net.modfest.platform.data.BoothStatus;

public class BoothStatusArgument extends StringRepresentableArgument<BoothStatus> {
	private BoothStatusArgument() {
		super(BoothStatus.CODEC, BoothStatus::values);
	}

	public static BoothStatusArgument boothStatus() {
		return new BoothStatusArgument();
	}

	public static BoothStatus getBoothStatus(CommandContext<CommandSourceStack> context, String name) {
		return context.getArgument(name, BoothStatus.class);
	}
}
