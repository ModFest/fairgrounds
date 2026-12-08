package net.modfest.commands.arguments;

import com.mojang.brigadier.arguments.ArgumentType;
import com.mojang.brigadier.context.CommandContext;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.arguments.SerializableArgument;
import net.minecraft.commands.arguments.StringRepresentableArgument;
import net.modfest.platform.data.WarpCoordinates;

public class WarpDirectionArgument extends StringRepresentableArgument<WarpCoordinates.Direction> {
	public static final WarpDirectionArgument INSTANCE = new WarpDirectionArgument();
	public static final Type<WarpDirectionArgument> TYPE = SerializableArgument.singletonType(INSTANCE);

	private WarpDirectionArgument() {
		super(WarpCoordinates.Direction.CODEC, WarpCoordinates.Direction::values);
	}

	public static ArgumentType<WarpCoordinates.Direction> warpDirection() {
		return INSTANCE.toBrigadier();
	}

	public static WarpCoordinates.Direction getWarpDirection(CommandContext<CommandSourceStack> context, String name) {
		return context.getArgument(name, WarpCoordinates.Direction.class);
	}

	@Override
	public Type<WarpDirectionArgument> type() {
		return TYPE;
	}
}
