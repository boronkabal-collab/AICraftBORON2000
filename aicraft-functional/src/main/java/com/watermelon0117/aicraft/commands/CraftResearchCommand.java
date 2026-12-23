package com.watermelon0117.aicraft.commands;

import com.mojang.brigadier.Command;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.watermelon0117.aicraft.items.MainItem;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.ChatFormatting;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.RegisterCommandsEvent;

@EventBusSubscriber(modid="aicraft")
public final class CraftResearchCommand {
    @SubscribeEvent public static void register(RegisterCommandsEvent event) {
        event.getDispatcher().register(LiteralArgumentBuilder.<CommandSourceStack>literal("craftresearch").executes(ctx -> {
            var player=ctx.getSource().getPlayerOrException();
            String report=MainItem.getAICraftData(player.getMainHandItem()).getString("craftResearch");
            if(report.isBlank()) {player.sendSystemMessage(Component.literal("У предмета в основной руке нет сохранённого исследования."));return 0;}
            for(String line:report.split("\\R")) {
                if(line.isBlank())continue;
                if(line.startsWith("https://")||line.startsWith("http://"))
                    player.sendSystemMessage(Component.literal(line).withStyle(style -> style.withColor(ChatFormatting.AQUA)
                        .withUnderlined(true).withClickEvent(new ClickEvent(ClickEvent.Action.OPEN_URL,line))));
                else player.sendSystemMessage(Component.literal(line));
            }
            return Command.SINGLE_SUCCESS;
        }));
    }
}
