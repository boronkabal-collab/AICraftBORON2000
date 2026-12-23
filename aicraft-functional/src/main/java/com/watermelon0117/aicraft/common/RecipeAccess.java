package com.watermelon0117.aicraft.common;
import java.util.*;
import java.util.function.Supplier;
import net.minecraft.world.entity.player.Player;
public final class RecipeAccess {
 private static final ThreadLocal<Deque<UUID>> ACTIVE=ThreadLocal.withInitial(ArrayDeque::new);
 public static UUID current(){var stack=ACTIVE.get();if(!stack.isEmpty())return stack.peek();var p=net.neoforged.neoforge.common.CommonHooks.getCraftingPlayer();return p==null?null:p.getUUID();}
 public static <T>T as(Player player,Supplier<T> body){if(player==null)return body.get();var stack=ACTIVE.get();stack.push(player.getUUID());try{return body.get();}finally{stack.pop();if(stack.isEmpty())ACTIVE.remove();}}
}
