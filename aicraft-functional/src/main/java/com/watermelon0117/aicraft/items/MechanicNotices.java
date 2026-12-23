package com.watermelon0117.aicraft.items;

import com.watermelon0117.aicraft.common.SpecialItemManager;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import net.minecraft.ChatFormatting;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.StringTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.saveddata.SavedData;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

/** One chat notice per built-in mechanic. Delivery is retried until a player is online. */
@EventBusSubscriber(modid = "aicraft")
public final class MechanicNotices {
    /** Items whose mechanics already existed before chat notices. They are not announced again. */
    private static final Set<String> ALREADY_TOLD = Set.of(
            "Birch Pickaxe__f860aad407c67a04",
            "Wooden Apple Press__f593ddcc73b1db8d",
            "Wooden Apple Press__470649cf30e526e9",
            "Wooden Stilts__17e78e2e65fed42d",
            "Wooden Mallet__e6100425ad80ff8a",
            "Tallow Wick__a282184927ca2558",
            "Wooden Sticks__853b9bd1eb056fa1",
            "Wooden Raft__e746ea2042ea5199",
            "Wooden Helmet__814b93b54c178e70",
            "Rocket Boots__e275538b8bfff27e");

    private MechanicNotices() {}

    /** First tooltip line for a built-in mechanic, or empty when the item has none. */
    public static String usage(ItemStack stack) {
        if(EngineeringHydrogenBomb.matches(stack))return EngineeringHydrogenBomb.usage();
        String reworked=ReworkedFiveItems.usage(stack);
        if(!reworked.isEmpty())return reworked;
        String workshop = WorkshopItems.kind(stack);
        if (!workshop.isEmpty()) return switch (workshop) {
            case "pickaxe" -> "Деревянный уровень: камень и уголь. Прочность 96.";
            case "mallet" -> "ПКМ: 1 булыжник из инвентаря → 1 гравий. Прочность 96; пауза 1 с.";
            case "wick" -> "ПКМ по поверхности: установить свечу. Поджечь огнивом.";
            case "raft" -> "ПКМ: развернуть бамбуковый плот на двоих. ПКМ по плоту: сесть; Shift: выйти.";
            case "tinder" -> "ПКМ: разжечь костёр, свечу или огонь. Прочность 64.";
            case "campfire" -> "ПКМ: поставить костёр. Каменный обод не обжигает тех, кто стоит внутри.";
            case "fat" -> "Топливо печи на 8 переплавок. ПКМ: съесть, +1 значок голода.";
            case "abrasive" -> "ПКМ по камню или булыжнику: гравий. По гравию: песок. По другой руке: +32 прочности.";
            case "trap" -> "ПКМ по блоку: поставить. Через 2 с поджигает того, кто наступит. Одноразовая.";
            case "wire" -> "ПКМ по стороне блока: поставить крюк для натяжной лески.";
            case "snare" -> "ПКМ по блоку: поставить. Через 2 с сильно замедляет того, кто наступит. Одноразовая.";
            case "venom" -> "ПКМ: бросить. Всплеск поджигает и отравляет. Бутылочка возвращается.";
            case "pet" -> "ПКМ: вылупить маленького магмового питомца. Он следует за тобой и бьёт монстров.";
            case "needle" -> "ПКМ: починить кожаную броню или элитры в другой руке на 40 прочности.";
            case "flag" -> "ПКМ по блоку: поставить бело-сине-красное знамя.";
            case "plainflag" -> "ПКМ по блоку: поставить белое знамя с красными полосами.";
            case "blueyellow" -> "ПКМ по блоку: поставить знамя с синим верхом и жёлтым низом.";
            case "cartridge" -> "ПКМ: выстрелить. При попадании небольшой взрыв, блоки не ломает.";
            case "ebomb" -> "ПКМ: бросить. При попадании взрыв ломает блоки, слабее динамита.";
            case "guided" -> "ПКМ: бросить. Пока летит, поворачивается за взглядом. Взрыв как у изумрудной бомбы.";
            case "waterbomb" -> "ПКМ: бросить. Тушит огонь и горящих. Ранит ифритов и эндерменов.";
            case "quarry" -> "ПКМ по камню: выемка 3×3 на 4 блока. Руда выпадает, сундуки целы.";
            case "reinforced" -> "ПКМ по камню: выемка 5×5 на 6 блоков. Руда выпадает, сундуки целы.";
            case "ironcharge" -> "ПКМ по камню: ровный шпур 1×1 на 8 блоков. Руда выпадает.";
            case "dynamite" -> "ПКМ: заложить. Через 1 с взрыв сильнее TNT.";
            case "greenore" -> "ПКМ: раздробить в необработанное железо.";
            case "granules" -> "ПКМ: 9 гранул из инвентаря → 1 железный слиток.";
            case "collage" -> "ПКМ по стороне блока: повесить рамку с бело-сине-красным знаменем.";
            case "rug" -> "ПКМ по блоку: постелить синий и жёлтый ковёр. Стоя на паре — скорость.";
            default -> "ПКМ: превратить одну связку в 4 обычные палки.";
        };
        String wooden = WoodenUtilities.kind(stack);
        if (!wooden.isEmpty()) return switch (wooden) {
            case "stilts" -> "ПКМ: надеть на ноги. Подъём на блок без прыжка; не защищают от падения.";
            case "helmet" -> "ПКМ: надеть на голову. +2 единицы брони.";
            default -> "ПКМ: 2 яблока + бутылочка → яблочный сок. Восстанавливает 6 ед. голода.";
        };
        if (JetBoots.matches(stack)) return "ПКМ: надеть в свободный слот обуви.";
        if (RivetGun.matches(stack)) return "ПКМ: 3 заклёпки за 3 железных самородка.";
        return "";
    }

    public static void publish(MinecraftServer server, ServerPlayer extra) {
        if (server == null) return;
        State state = State.get(server);
        List<ServerPlayer> players = new ArrayList<>(server.getPlayerList().getPlayers());
        if (extra != null && !players.contains(extra)) players.add(extra);
        List<Component> messages = collect(SpecialItemManager.ServerSide.data().data.values(), state, !players.isEmpty());
        for (Component message : messages) for (ServerPlayer player : players) player.sendSystemMessage(message);
    }

    static List<Component> collect(Iterable<ItemStack> items, State state, boolean playersOnline) {
        if (!state.seeded) {
            state.announced.addAll(ALREADY_TOLD);
            state.seeded = true;
            state.setDirty();
        }
        List<Component> messages = new ArrayList<>();
        if (!playersOnline) return messages;
        for (ItemStack stack : items) {
            String id = MainItem.getID(stack);
            String line = usage(stack);
            if (id == null || line.isEmpty() || state.announced.contains(id)) continue;
            String name = MainItem.getAICraftData(stack).getString("name");
            if (name.isBlank()) name = id;
            messages.add(message(name, line));
            state.announced.add(id);
            state.setDirty();
        }
        return messages;
    }

    static MutableComponent message(String name, String line) {
        return Component.literal("Механика готова: ").withStyle(ChatFormatting.GOLD)
                .append(Component.literal(name).withStyle(ChatFormatting.YELLOW))
                .append(Component.literal(" — " + line));
    }

    @SubscribeEvent
    public static void tick(ServerTickEvent.Post event) {
        if (event.getServer().getTickCount() % 100 != 0) return;
        publish(event.getServer(), null);
    }

    public static final class State extends SavedData {
        private static final String NAME = "aicraft_mechanic_notices";
        public boolean seeded;
        public final Set<String> announced = new HashSet<>();

        static State get(MinecraftServer server) {
            ServerLevel overworld = server.overworld();
            return overworld.getDataStorage().computeIfAbsent(new SavedData.Factory<>(State::new, State::load), NAME);
        }

        @Override
        public CompoundTag save(CompoundTag tag, HolderLookup.Provider registries) {
            tag.putBoolean("seeded", seeded);
            ListTag ids = new ListTag();
            for (String id : announced) ids.add(StringTag.valueOf(id));
            tag.put("announced", ids);
            return tag;
        }

        static State load(CompoundTag tag, HolderLookup.Provider registries) {
            State state = new State();
            state.seeded = tag.getBoolean("seeded");
            ListTag ids = tag.getList("announced", Tag.TAG_STRING);
            for (int i = 0; i < ids.size(); i++) state.announced.add(ids.getString(i));
            return state;
        }
    }
}
