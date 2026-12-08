package net.modfest.commands.arguments;

import com.mojang.brigadier.arguments.ArgumentType;
import com.mojang.brigadier.context.CommandContext;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.arguments.SerializableArgument;
import net.minecraft.commands.arguments.StringRepresentableArgument;
import net.modfest.platform.data.BoothStatus;

public class BoothStatusArgument extends StringRepresentableArgument<BoothStatus> {
	public static final BoothStatusArgument INSTANCE = new BoothStatusArgument();
	public static final Type<BoothStatusArgument> TYPE = SerializableArgument.singletonType(INSTANCE);

	private BoothStatusArgument() {
		super(BoothStatus.CODEC, BoothStatus::values);
	}

	public static ArgumentType<BoothStatus> boothStatus() {
		return INSTANCE.toBrigadier();
	}

	public static BoothStatus getBoothStatus(CommandContext<CommandSourceStack> context, String name) {
		return context.getArgument(name, BoothStatus.class);
	}

	@Override
	public Type<BoothStatusArgument> type() {
		return TYPE;
	}
}
