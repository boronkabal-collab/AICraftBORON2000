package com.watermelon0117.aicraft.init;

import com.watermelon0117.aicraft.AICraftingTable;
import com.watermelon0117.aicraft.commands.MyItemArgument;
import net.minecraft.commands.synchronization.ArgumentTypeInfo;
import net.minecraft.commands.synchronization.ArgumentTypeInfos;
import net.minecraft.commands.synchronization.SingletonArgumentInfo;
import net.minecraft.core.registries.BuiltInRegistries;
import net.neoforged.neoforge.registries.DeferredHolder;
import net.neoforged.neoforge.registries.DeferredRegister;

public class ArgumentInit {
    public static final DeferredRegister<ArgumentTypeInfo<?, ?>> ARGUMENTS =
            DeferredRegister.create(BuiltInRegistries.COMMAND_ARGUMENT_TYPE, AICraftingTable.MODID);
    private static final DeferredHolder<ArgumentTypeInfo<?, ?>, SingletonArgumentInfo<MyItemArgument>> MY_COMMAND_ARGUMENT_TYPE =
            ARGUMENTS.register("my_item", () -> ArgumentTypeInfos.registerByClass(MyItemArgument.class,
                    SingletonArgumentInfo.contextFree(MyItemArgument::item)));
}
