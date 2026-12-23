package com.watermelon0117.aicraft.common;

import com.google.gson.*;
import com.watermelon0117.aicraft.AICraftingTable;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.storage.LevelResource;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.ServerChatEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import java.nio.file.*;
import java.util.*;

// Legacy continuation messages disabled: manual stop lives in the engineering table.
public final class EngineeringContinuation {
    private static final Map<UUID,Set<String>> shown = new HashMap<>();
    private static final Map<UUID,ServerPlayer> sessions = new HashMap<>();
    private static Path root(ServerPlayer p) {
        return p.getServer().getWorldPath(LevelResource.ROOT).resolve("aicraft/engineering");
    }
    public static List<JsonObject> pendingFor(Path root, UUID owner) {
        var pending=new ArrayList<JsonObject>();
        Path folder=root.resolve("requests");
        if(!Files.isDirectory(folder))return pending;
        try(var files=Files.list(folder)) {
            for(Path path:files.filter(f->f.getFileName().toString().matches("[0-9a-f]{24}\\.json")).sorted().toList()) {
                try {
                    if(Files.size(path)>262144)continue;
                    JsonObject d=JsonParser.parseString(Files.readString(path)).getAsJsonObject();
                    if(!d.has("status")||!d.get("status").getAsString().equals("awaiting_user"))continue;
                    if(!d.has("requester_uuid")||!d.get("requester_uuid").getAsString().equals(owner.toString()))continue;
                    if(!d.has("continuation_token"))continue;
                    Path reply=root.resolve("continuation-replies").resolve(d.get("request_id").getAsString()+".json");
                    if(Files.exists(reply)) {
                        JsonObject prior=JsonParser.parseString(Files.readString(reply)).getAsJsonObject();
                        if(prior.has("token")&&prior.get("token").equals(d.get("continuation_token")))continue;
                    }
                    pending.add(d);
                } catch(Exception ignored) {}
            }
        } catch(Exception ignored) {}
        return pending;
    }
    @SubscribeEvent public static void tick(ServerTickEvent.Post event) {
        var server=event.getServer();
        if(server.getTickCount()%40!=0)return;
        Set<UUID> online=new HashSet<>();
        for(var p:server.getPlayerList().getPlayers()) {
            UUID id=p.getUUID();online.add(id);
            if(sessions.put(id,p)!=p)shown.remove(id);
            var questions=pendingFor(root(p),id);
            var tokens=shown.computeIfAbsent(id,k->new HashSet<>());
            var activeTokens=new HashSet<String>();
            for(var d:questions){
                String token=d.get("continuation_token").getAsString();activeTokens.add(token);
                if(tokens.contains(token))continue;
                String name=d.has("item_name")?d.get("item_name").getAsString():"Предмет";
                String requestId=d.get("request_id").getAsString();
                String shortId=requestId.substring(0,8);
                var message=Component.literal("«"+name+"» ["+shortId+"]: 5 минут истекли, полная проверка не завершена. Рабочая версия, если есть, сохранена. Продолжить ещё на 5 минут? ");
                message.append(Component.literal("[Да]").withStyle(style->style.withColor(net.minecraft.ChatFormatting.GREEN)
                    .withClickEvent(new net.minecraft.network.chat.ClickEvent(net.minecraft.network.chat.ClickEvent.Action.SUGGEST_COMMAND,"да "+shortId))));
                message.append(Component.literal(" "));
                message.append(Component.literal("[Нет]").withStyle(style->style.withColor(net.minecraft.ChatFormatting.RED)
                    .withClickEvent(new net.minecraft.network.chat.ClickEvent(net.minecraft.network.chat.ClickEvent.Action.SUGGEST_COMMAND,"нет "+shortId))));
                message.append(Component.literal(" — нажми вариант и отправь сообщение. Без ответа эта заявка на паузе."));
                p.sendSystemMessage(message);tokens.add(token);
            }
            tokens.retainAll(activeTokens);
        }
        shown.keySet().retainAll(online);sessions.keySet().retainAll(online);
    }
    public static JsonObject select(List<JsonObject> questions,String prefix){
        if(prefix.isEmpty())return questions.size()==1?questions.get(0):null;
        if(!prefix.matches("[0-9a-f]{8,24}"))return null;
        var matches=questions.stream().filter(d->d.get("request_id").getAsString().startsWith(prefix)).toList();
        return matches.size()==1?matches.get(0):null;
    }
    @SubscribeEvent public static void chat(ServerChatEvent event) {
        String[] parts=event.getRawText().strip().toLowerCase(Locale.ROOT).split("\\s+");
        String answer=parts[0];
        if(parts.length>2||!Set.of("да","нет","yes","no").contains(answer))return;
        ServerPlayer p=event.getPlayer();var questions=pendingFor(root(p),p.getUUID());
        if(questions.isEmpty())return;
        event.setCanceled(true);
        JsonObject d=select(questions,parts.length==2?parts[1]:"");
        if(d==null){p.sendSystemMessage(Component.literal("Есть несколько заявок или номер устарел. Укажи номер из вопроса: да <номер> / нет <номер>."));return;}
        String id=d.get("request_id").getAsString();
        if(!id.matches("[0-9a-f]{24}"))return;
        try {
            Path folder=root(p).resolve("continuation-replies");Files.createDirectories(folder);
            Path dest=folder.resolve(id+".json"), temp=Files.createTempFile(folder,id,".tmp");
            JsonObject reply=new JsonObject();reply.addProperty("requester_uuid",p.getUUID().toString());
            reply.addProperty("token",d.get("continuation_token").getAsString());
            boolean yes=answer.equals("да")||answer.equals("yes");
            reply.addProperty("answer",yes?"yes":"no");reply.addProperty("answered_at",java.time.Instant.now().toString());
            Files.writeString(temp,new Gson().toJson(reply));
            try {Files.setPosixFilePermissions(temp,java.nio.file.attribute.PosixFilePermissions.fromString("rw-rw----"));}
            catch(UnsupportedOperationException ignored) {}
            Files.move(temp,dest,StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING);
            p.sendSystemMessage(Component.literal(yes?"Ответ принят: продолжим генерацию ещё на 5 минут.":"Ответ принят: генерация остановлена, предмет сохранён."));
        } catch(Exception e) {
            p.sendSystemMessage(Component.literal("Не удалось сохранить ответ. Повтори да / нет."));
            System.err.println("AICRAFT_CONTINUATION_REPLY "+e);
        }
    }
}
