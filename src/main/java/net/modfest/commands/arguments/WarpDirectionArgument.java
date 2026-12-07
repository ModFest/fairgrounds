package net.modfest.commands.arguments;

import com.mojang.brigadier.context.CommandContext;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.arguments.StringRepresentableArgument;
import net.modfest.platform.data.WarpCoordinates;

public class WarpDirectionArgument extends StringRepresentableArgument<WarpCoordinates.Direction> {
	private WarpDirectionArgument() {
		super(WarpCoordinates.Direction.CODEC, WarpCoordinates.Direction::values);
	}

	public static WarpDirectionArgument warpDirection() {
		return new WarpDirectionArgument();
	}

	public static WarpCoordinates.Direction getWarpDirection(CommandContext<CommandSourceStack> context, String name) {
		return context.getArgument(name, WarpCoordinates.Direction.class);
	}
}
