package com.watermelon0117.aicraft.nativecode;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.*;
import net.minecraft.network.*;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.world.item.*;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.phys.Vec3;
import java.util.UUID;

public final class NativeTestSupport {
    public static ServerPlayer player(GameTestHelper h,BlockPos relative) {
        var cookie=CommonListenerCookie.createInitial(new com.mojang.authlib.GameProfile(UUID.randomUUID(),"native-fixture"),false);
        var p=new ServerPlayer(h.getLevel().getServer(),h.getLevel(),cookie.gameProfile(),cookie.clientInformation());
        var connection=new Connection(PacketFlow.SERVERBOUND);new io.netty.channel.embedded.EmbeddedChannel(connection);
        p.connection=new ServerGamePacketListenerImpl(h.getLevel().getServer(),connection,p,cookie);
        // Expire vanilla login protection using actual server-player ticks before testing damage.
        p.setGameMode(net.minecraft.world.level.GameType.SURVIVAL);
        for (int i=0;i<60;i++) p.tick();
        p.setPos(Vec3.atBottomCenterOf(h.absolutePos(relative)));p.setOnGround(true);return p;
    }
    /** Drives normal inventory processing and the real player-tick event bus for an isolated fixture.
     * The fixture is not connected to the server player list; world/server ticks run naturally.
     * Call once per player. This does not call any generated mechanic's private scheduler.
     */
    public static void tickInventory(GameTestHelper h, net.minecraft.world.entity.player.Player player) {
        Runnable tick = () -> {
            player.getInventory().tick();
            net.neoforged.neoforge.common.NeoForge.EVENT_BUS.post(
                new net.neoforged.neoforge.event.tick.PlayerTickEvent.Post(player));
        };
        tick.run(); // Initialize the equipped fixture before immediate assertions.
        h.onEachTick(tick);
    }
    public static ItemStack item(String module) {
        var item=com.watermelon0117.aicraft.gpt.GeneratedItem.makeItem(new com.watermelon0117.aicraft.gpt.opanai.ItemResult(),"native-fixture","Fixture");
        var root=item.getOrDefault(DataComponents.CUSTOM_DATA,CustomData.EMPTY).copyTag();root.getCompound("aicraft").putString("nativeClass",module);
        item.set(DataComponents.CUSTOM_DATA,CustomData.of(root));return item;
    }
}
