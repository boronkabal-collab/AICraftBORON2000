package com.watermelon0117.aicraft.dynamic;
import com.google.gson.*;
import com.watermelon0117.aicraft.items.MainItem;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.storage.LevelResource;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import net.neoforged.neoforge.event.server.ServerStoppingEvent;
import java.net.URLClassLoader;
import java.nio.file.*;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

/** Loads ordinary Java plugins beside the mod. No registry changes or game restart. */
@EventBusSubscriber(modid="aicraft")
public final class DynamicModules {
    public static final int API_VERSION=1;
    private static final Gson JSON=new GsonBuilder().setPrettyPrinting().create();
    static final Map<String,Loaded> active=new ConcurrentHashMap<>();
    static final Map<String,Loaded> testing=new ConcurrentHashMap<>();
    private static final Map<String,Long> rejectedMessages=new java.util.HashMap<>();
    private static MinecraftServer owner;
    private static boolean catalogSyncPending;
    private static Path root;
    record Loaded(DynamicMechanic mechanic,ModuleScope scope,URLClassLoader loader,JsonObject manifest) {
        void close(String supersededBy){if(supersededBy!=null)scope.closeSuperseded(supersededBy);else scope.close();try{mechanic.onUnload();}catch(Exception|LinkageError|AssertionError e){System.err.println("AICRAFT_DYNAMIC_UNLOAD "+e);}try{loader.close();}catch(java.io.IOException ignored){}}
    }
    public static String targetKey(ItemStack stack){
        if(stack.isEmpty())return "";String id=MainItem.getID(stack);
        return id!=null&&!id.isBlank()?"generated:"+id:"item:"+BuiltInRegistries.ITEM.getKey(stack.getItem());
    }
    public static DynamicMechanic find(ItemStack stack){var value=active.get(targetKey(stack));return value==null?null:value.mechanic;}
    public static DynamicMechanic find(ItemStack stack,net.minecraft.world.entity.player.Player player){
        var value=player!=null?testing.get(targetKey(stack)):null;
        return value==null||!player.getStringUUID().equals(string(value.manifest,"test_player_uuid"))?find(stack):value.mechanic;
    }
    public static boolean has(ItemStack stack){return find(stack)!=null||testing.containsKey(targetKey(stack));}
    public static boolean hasTestTarget(String target){return testing.containsKey(target);}
    private static boolean testManifest(JsonObject m){return m.has("test_player_uuid");}
    private static Map<String,Loaded> binding(JsonObject m){return testManifest(m)?testing:active;}
    static boolean approvedForClient(JsonObject manifest,boolean test) {
        if(!ReleaseSignatures.required())return true;
        var target=manifest.get("target_key");
        if(target==null||!target.isJsonPrimitive()||!target.getAsJsonPrimitive().isString())return false;
        var loaded=(test?testing:active).get(target.getAsString());
        return loaded!=null && loaded.manifest.equals(manifest);
    }
    private static Path activeFolder(JsonObject m){return root.resolve(testManifest(m)?"test-active":"active");}
    public static void failFor(String target,boolean test,Throwable error){
        if(!test){fail(target,error);return;}
        var failed=testing.remove(target);if(failed!=null){
            // Publish the exact run failure before removing its active marker.
            try{respond(string(failed.manifest,"test_run_id"),failed.manifest,"runtime_failed",error.toString());}
            catch(Exception receiptError){System.err.println("AICRAFT_TEST_FAILURE_RECEIPT "+receiptError);}
            failed.close(null);try{Files.deleteIfExists(root.resolve("test-active").resolve(keyFile(target)));}catch(Exception ignored){}
            System.err.println("AICRAFT_TEST_MODULE_FAILURE "+target+" "+error);
        }
    }
    public static Path root(MinecraftServer server){return server.getWorldPath(LevelResource.ROOT).toAbsolutePath().normalize().resolve("aicraft/engineering");}
    private static void ensure(MinecraftServer server) throws Exception {
        if(owner==server)return;
        stop();owner=server;root=root(server);
        for(String directory:List.of("inbox","responses","active","modules","cache","processed","requests","test-active"))Files.createDirectories(root.resolve(directory));
        try(var files=Files.list(root.resolve("active"))){
            for(Path path:files.filter(p->p.toString().endsWith(".json")).sorted().toList()) {
                try {var manifest=read(path);if(!manifest.has("disabled")||!manifest.get("disabled").getAsBoolean())load(manifest,true);}
                catch(Exception|LinkageError|AssertionError error){System.err.println("AICRAFT_DYNAMIC_RESTORE_FAILED "+path.getFileName()+" "+error);}
            }
        }
    }
    @SubscribeEvent public static void tick(ServerTickEvent.Post event){
        MinecraftServer server=event.getServer();
        try {ensure(server);if(server.getTickCount()%20==0){processNow(server);com.watermelon0117.aicraft.common.EngineeringRequests.notifyRejections(server);}}
        catch(Exception error){System.err.println("AICRAFT_DYNAMIC_POLL_FAILED "+error);}
        for(var value:List.copyOf(active.values()))value.scope.tick();
        for(var value:List.copyOf(testing.values()))value.scope.tick();
        if(catalogSyncPending){
            catalogSyncPending=false;
            try{com.watermelon0117.aicraft.common.SpecialItemManager.ServerSide.syncCatalog();}
            catch(RuntimeException|LinkageError|AssertionError error){System.err.println("AICRAFT_CATALOG_SYNC_FAILED "+error.getClass().getSimpleName());}
        }
    }
    @SubscribeEvent public static void vanillaUse(net.neoforged.neoforge.event.entity.player.PlayerInteractEvent.RightClickItem event) {
        if(!(event.getLevel() instanceof net.minecraft.server.level.ServerLevel level))return;
        var stack=event.getItemStack();if(MainItem.isMainItem(stack)||!has(stack))return;
        if(com.watermelon0117.aicraft.nativecode.NativeRuntime.run("use",stack,level,event.getEntity(),null,event.getEntity().position())) {
            event.setCancellationResult(net.minecraft.world.InteractionResult.SUCCESS);event.setCanceled(true);
        }
    }
    @SubscribeEvent public static void stopping(ServerStoppingEvent event){if(owner==event.getServer())stop();}
    public static void clientMessage(MinecraftServer server,java.util.UUID playerId,String target,String channel,JsonObject data) {
        if(server!=owner||!server.isSameThread())return;
        var player=server.getPlayerList().getPlayer(playerId);var loaded=FixtureServerDriver.BOT.equals(playerId)&&testing.containsKey(target)?testing.get(target):active.get(target);
        if(player==null||loaded==null||!loaded.scope.isActive())return;
        try{LocalModuleBridge.validate(channel,data);loaded.mechanic.onClientMessage(player,channel,data);}
        catch(Exception|AssertionError e){
            // Network input is untrusted: a malformed player packet must not unload
            // the shared mechanic for everybody else on the server.
            String key=playerId+"/"+target;long now=System.currentTimeMillis();
            if(now-rejectedMessages.getOrDefault(key,0L)>10000){if(rejectedMessages.size()>512)rejectedMessages.clear();rejectedMessages.put(key,now);System.err.println("AICRAFT_DYNAMIC_CLIENT_INPUT_REJECTED "+target+" "+e.getClass().getSimpleName());}
        }catch(LinkageError e){failFor(target,testing.get(target)==loaded,e);}
    }
    public static void stop(){for(var v:List.copyOf(testing.values()))v.close(null);testing.clear();LocalModuleBridge.clear();rejectedMessages.clear();for(var value:List.copyOf(active.values()))value.close(null);active.clear();catalogSyncPending=false;owner=null;root=null;}
    private static String string(JsonObject json,String key){if(!json.has(key)||json.get(key).isJsonNull())throw new IllegalArgumentException("Missing "+key);return json.get(key).getAsString();}
    private static JsonObject read(Path path) throws java.io.IOException {if(Files.size(path)>262144)throw new IllegalArgumentException("Manifest too large");return JsonParser.parseString(Files.readString(path,StandardCharsets.UTF_8)).getAsJsonObject();}
    static String hash(byte[] data) throws Exception{return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(data));}
    private static String keyFile(String target) throws Exception{return hash(target.getBytes(StandardCharsets.UTF_8)).substring(0,32)+".json";}
    private static void write(Path path,JsonObject value) throws java.io.IOException {
        Files.createDirectories(path.getParent());Path temp=path.resolveSibling(path.getFileName()+".tmp");Files.writeString(temp,JSON.toJson(value),StandardCharsets.UTF_8);
        try{Files.move(temp,path,StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING);}catch(AtomicMoveNotSupportedException e){Files.move(temp,path,StandardCopyOption.REPLACE_EXISTING);}
    }
    private static Path fallback(String target) throws Exception {
        return root.resolve("fallback").resolve(keyFile(target));
    }
    private static boolean eligibleFallback(JsonObject previous,String target,String successor) {
        if(previous==null||testManifest(previous)||flag(previous,"disabled")
                ||!target.equals(string(previous,"target_key")))return false;
        String sha=string(previous,"sha256");
        return sha.matches("[0-9a-f]{64}")&&!sha.equals(successor)
                && Files.notExists(root.resolve("responses").resolve("runtime-"+sha+".json"),LinkOption.NOFOLLOW_LINKS);
    }
    private static void publishSigned(String target,Path path,JsonObject manifest,JsonObject previous) throws Exception {
        String successor=string(manifest,"sha256");
        // Republishing identical bytes must not replace a useful fallback with itself.
        if(previous!=null&&successor.equals(string(previous,"sha256"))){write(path,manifest);return;}
        Path backup=fallback(target);
        JsonObject saved=Files.isRegularFile(backup,LinkOption.NOFOLLOW_LINKS)?read(backup):null;
        JsonObject next=null;
        if(eligibleFallback(previous,target,successor)){
            try{
                ReleaseSignatures.verify(previous);
                next=new JsonObject();next.addProperty("for_sha256",successor);next.add("previous",previous);
            }catch(SecurityException revoked){
                System.err.println("AICRAFT_FALLBACK_REJECTED "+target+" "+revoked);
            }
        }
        if(next!=null)write(backup,next);else Files.deleteIfExists(backup);
        try{write(path,manifest);}
        catch(Exception failure){
            try{if(saved!=null)write(backup,saved);else Files.deleteIfExists(backup);}
            catch(Exception restoreError){failure.addSuppressed(restoreError);}
            throw failure;
        }
    }
    private static void restoreFallback(String target,String failedSha) throws Exception {
        Path backup=fallback(target);
        if(!Files.isRegularFile(backup,LinkOption.NOFOLLOW_LINKS))return;
        JsonObject saved;
        // Consume before running any module code, including a failing onLoad.
        try{saved=read(backup);}finally{Files.delete(backup);}
        if(!failedSha.equals(string(saved,"for_sha256")))return;
        var previous=saved.getAsJsonObject("previous");
        if(!eligibleFallback(previous,target,failedSha))return;
        load(previous,true); // Recheck signature, source JAR and cache. No new request receipt.
        System.out.println("AICRAFT_FALLBACK_RESTORED "+target+" sha256="+string(previous,"sha256"));
    }
    private static void validateRequest(JsonObject manifest) throws Exception {
        String id=string(manifest,"request_id");if(!id.matches("[0-9a-f]{24}"))throw new IllegalArgumentException("Invalid request ID");
        var request=read(root.resolve("requests").resolve(id+".json"));
        String target=request.has("target_key")?string(request,"target_key"):request.has("generated_item_id")?"generated:"+string(request,"generated_item_id"):"item:"+string(request,"item_registry_id");
        if(!target.equals(string(manifest,"target_key")))throw new IllegalArgumentException("Module target differs from engineering request");
        if(!"unload".equals(manifest.has("action")?string(manifest,"action"):"load") && request.has("item_registry_id") && string(request,"item_registry_id").startsWith("minecraft:"))
            throw new IllegalArgumentException("Vanilla Minecraft items cannot be modified");
    }
    private static void load(JsonObject manifest,boolean restoring) throws Exception {
        if(!manifest.has("api_version")||manifest.get("api_version").getAsInt()!=API_VERSION)throw new IllegalArgumentException("Unsupported dynamic API version");
        String target=string(manifest,"target_key");if(target.isBlank())throw new IllegalArgumentException("Empty target");
        if(target.startsWith("item:minecraft:"))throw new IllegalArgumentException("Vanilla Minecraft items cannot be modified");
        if(!restoring)validateRequest(manifest);
        if(!restoring){
            String requestId=string(manifest,"request_id");
            Path stop=root.resolve("stop-requests").resolve(requestId+".json");
            if(Files.isRegularFile(stop)){
                var marker=read(stop);var request=read(root.resolve("requests").resolve(requestId+".json"));
                if(requestId.equals(string(marker,"request_id"))&&string(request,"requester_uuid").equals(string(marker,"requester_uuid")))
                    throw new IllegalStateException("Owner requested safe stop; new publication blocked");
            }
        }
        String jar=string(manifest,"jar"),digest=string(manifest,"sha256"),entry=string(manifest,"entry_class");
        if(!jar.matches("[A-Za-z0-9_.-]+\\.jar")||!digest.matches("[0-9a-f]{64}")||!entry.matches("aicraft\\.dynamic\\.[A-Za-z_$][A-Za-z0-9_$.]*"))throw new IllegalArgumentException("Invalid module artifact metadata");
        Path artifact=root.resolve("modules").resolve(jar);
        if(!Files.isRegularFile(artifact,LinkOption.NOFOLLOW_LINKS)||Files.size(artifact)>4*1024*1024)throw new IllegalArgumentException("Missing/oversized module jar");
        byte[] bytes=Files.readAllBytes(artifact);if(!hash(bytes).equals(digest))throw new IllegalArgumentException("Module SHA256 mismatch");
        ReleaseSignatures.verify(manifest);
        Path cached=root.resolve("cache").resolve(digest+".jar");if(!Files.exists(cached))Files.write(cached,bytes,StandardOpenOption.CREATE_NEW);
        if(ReleaseSignatures.required()&&!Files.isRegularFile(cached,LinkOption.NOFOLLOW_LINKS))throw new SecurityException("Invalid signed module cache file");
        if(!hash(Files.readAllBytes(cached)).equals(digest))throw new IllegalArgumentException("Cached module SHA256 mismatch");
        var loader=new URLClassLoader(new java.net.URL[]{cached.toUri().toURL()},DynamicMechanic.class.getClassLoader());
        String generation=digest.substring(0,16)+"/"+(manifest.has("version")&&!manifest.get("version").isJsonNull()?manifest.get("version").getAsString():"unknown");
        boolean test=testManifest(manifest);
        if(test&&(!Boolean.getBoolean("aicraft.test.main_server")||!FixtureServerDriver.matchesTest(manifest)))throw new IllegalArgumentException("Invalid test actor");
        if(test&&testing.containsKey(target)&&!string(testing.get(target).manifest,"test_run_id").equals(string(manifest,"test_run_id")))throw new IllegalArgumentException("Test target already leased");
        ModuleScope scope=new ModuleScope(owner,target,generation,test?UUID.fromString(string(manifest,"test_player_uuid")):null);DynamicMechanic mechanic=null;
        try {
            Class<?> type=Class.forName(entry,true,loader);
            if(type.getClassLoader()!=loader)throw new IllegalArgumentException("Entry must come from the external jar");
            // PREPARE: onLoad runs while the scope is inactive; the previously active version
            // keeps serving the target, so a failed load never removes a working module.
            mechanic=type.asSubclass(DynamicMechanic.class).getDeclaredConstructor().newInstance();
            if(!restoring && target.startsWith("generated:")) {
                String usage=mechanic.description();
                if(usage==null || usage.isBlank()) throw new IllegalArgumentException("Generated item requires description(): Russian activation controls and actual effect, up to 160 characters");
                if(usage.codePointCount(0,usage.length())>160 || usage.contains("…") || usage.contains("..."))
                    throw new IllegalArgumentException("description() must use complete instructions within 160 characters, without ellipses; rewrite rather than truncate");
            }
            if(test&&!FixtureServerDriver.BOT.toString().equals(string(manifest,"test_player_uuid"))){
                Class.forName("aicraft.dynamic.FixtureContext",true,loader).getMethod("bindActor",String.class).invoke(null,string(manifest,"test_player_uuid"));
            }
            mechanic.onLoad(scope);
            Path marker=activeFolder(manifest).resolve(keyFile(target));
            boolean signedPublication=!test&&ReleaseSignatures.required();
            if(!signedPublication)write(marker,manifest);
            Loaded replacement=new Loaded(mechanic,scope,loader,manifest.deepCopy());
            // SWITCH: stop the old listeners/tasks first, then activate and bind the new
            // version; on any failure the old version is reactivated untouched.
            Loaded previous=binding(manifest).get(target);
            JsonObject working=previous!=null&&previous.scope.isActive()?previous.manifest:null;
            if(previous!=null)previous.scope.deactivate();
            try{
                scope.activate();binding(manifest).put(target,replacement);
                // Commit last on the server thread. Failed activation leaves the old files intact.
                if(signedPublication){
                    if(restoring)write(marker,manifest);
                    else publishSigned(target,marker,manifest,working);
                }
            }catch(Throwable switchError){
                scope.deactivate();
                if(previous!=null){binding(manifest).put(target,previous);previous.scope.reactivate();}
                else binding(manifest).remove(target,replacement);
                throw switchError;
            }
            // The old generation frees only its own resources, marked superseded by this one,
            // so cleanup can spare resources the new generation now owns.
            if(previous!=null)previous.close(generation);
            if(!test && target.startsWith("generated:"))catalogSyncPending=true;
            System.out.println("AICRAFT_DYNAMIC_LOADED target="+target+" version="+manifest.get("version"));
        }catch(Exception|LinkageError|AssertionError error){scope.close();if(mechanic!=null)try{mechanic.onUnload();}catch(Exception|LinkageError|AssertionError ignored){}try{loader.close();}catch(Exception ignored){}throw error;}
    }
    public static void processNow(MinecraftServer server) throws Exception {
        if(!server.isSameThread())throw new IllegalStateException("Dynamic modules require server thread");ensure(server);
        try(var files=Files.list(root.resolve("inbox"))) {
            for(Path path:files.filter(p->p.getFileName().toString().matches("[A-Za-z0-9_-]{1,80}\\.json")).sorted().limit(8).toList()) {
                String job=path.getFileName().toString().replaceFirst("\\.json$","");JsonObject manifest=new JsonObject();
                try {
                    manifest=read(path);String action=manifest.has("action")?string(manifest,"action"):"load";
                    if(action.equals("unload")) {
                        validateRequest(manifest);String target=string(manifest,"target_key");
                        if(testManifest(manifest)&&testing.containsKey(target)&&!string(testing.get(target).manifest,"test_run_id").equals(string(manifest,"test_run_id")))throw new IllegalArgumentException("Cannot unload another test run");
                        if(!testManifest(manifest)&&ReleaseSignatures.required())Files.deleteIfExists(fallback(target));
                        Files.deleteIfExists(activeFolder(manifest).resolve(keyFile(target)));var old=binding(manifest).remove(target);if(old!=null){old.close(null);if(!testManifest(manifest)&&target.startsWith("generated:"))catalogSyncPending=true;}
                        respond(job,manifest,"unloaded","");
                    }else if(action.equals("load")){load(manifest,false);respond(job,manifest,"loaded","");}
                    else throw new IllegalArgumentException("Unknown action");
                }catch(Exception|LinkageError|AssertionError error){respond(job,manifest,"failed",error.toString());}
                Files.move(path,root.resolve("processed").resolve(path.getFileName()),StandardCopyOption.REPLACE_EXISTING);
            }
        }
    }
    private static void respond(String job,JsonObject manifest,String status,String message) throws Exception {
        JsonObject reply=manifest.deepCopy();reply.addProperty("status",status);reply.addProperty("message",message);reply.addProperty("server_pid",ProcessHandle.current().pid());reply.addProperty("updated_at",java.time.Instant.now().toString());
        write(root.resolve("responses").resolve(job+".json"),reply);
        if(testManifest(manifest))return;
        if("runtime_error".equals(status)&&ReleaseSignatures.required()){
            // Older observers use the target key. Keep their latest receipt as well as the per-SHA one.
            try{write(root.resolve("responses").resolve("runtime-"+keyFile(string(manifest,"target_key"))),reply);}
            catch(Exception copyError){System.err.println("AICRAFT_RUNTIME_COPY_FAILED "+copyError);}
        }
        if(manifest.has("request_id")&&string(manifest,"request_id").matches("[0-9a-f]{24}")) {
            Path requestPath=root.resolve("requests").resolve(string(manifest,"request_id")+".json");
            if(Files.exists(requestPath)){var request=read(requestPath);
                boolean reviewRequired = flag(request, "require_visual_review") || flag(request, "require_world_visual_evidence");
                boolean pendingReview = status.equals("loaded") && reviewRequired;
                request.addProperty("status",pendingReview?"processing":status.equals("loaded")?"completed":status);request.addProperty("response_path",root.resolve("responses").resolve(job+".json").toString());write(requestPath,request);
                if(request.has("requester_uuid")) {
                    var player=owner.getPlayerList().getPlayer(java.util.UUID.fromString(string(request,"requester_uuid")));
                    if(player!=null) {
                        String notice=pendingReview?"Модуль загружен, идёт проверка: "+request.get("item_name").getAsString():
                            status.equals("loaded")?"Механика подключена без перезапуска: "+request.get("item_name").getAsString():
                            status.equals("unloaded")?"Динамическая механика отключена.":"Ошибка динамической механики: "+message.substring(0,Math.min(200,message.length()));
                        player.sendSystemMessage(net.minecraft.network.chat.Component.literal(notice+
                            com.watermelon0117.aicraft.common.EngineeringRequests.queueSummary(owner,player.getUUID())));
                    }
                }
            }
        }
    }
    private static boolean flag(JsonObject object, String key) {
        return object.has(key) && object.get(key).isJsonPrimitive() && object.get(key).getAsBoolean();
    }

    public static void fail(String target,Throwable error) {
        Loaded failed=active.remove(target);if(failed==null)return;failed.close(null);
        if(target.startsWith("generated:"))catalogSyncPending=true;
        System.err.println("AICRAFT_DYNAMIC_RUNTIME_FAILURE target="+target+" "+error);
        try{var disabled=failed.manifest.deepCopy();disabled.addProperty("disabled",true);write(root.resolve("active").resolve(keyFile(target)),disabled);}
        catch(Exception disableError){System.err.println("AICRAFT_DYNAMIC_DISABLE_FAILED "+disableError);}
        boolean signed=ReleaseSignatures.required();
        String digest=string(failed.manifest,"sha256");
        try{respond("runtime-"+(signed?digest:keyFile(target).replace(".json","")),failed.manifest,"runtime_error",error.toString());}
        catch(Exception reportError){System.err.println("AICRAFT_DYNAMIC_REPORT_FAILED "+reportError);}
        if(signed)try{restoreFallback(target,digest);}
        catch(Exception|LinkageError|AssertionError restoreError){System.err.println("AICRAFT_FALLBACK_FAILED "+target+" "+restoreError);}
    }
}
