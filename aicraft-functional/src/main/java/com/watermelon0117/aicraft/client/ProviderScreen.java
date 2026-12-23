package com.watermelon0117.aicraft.client;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.watermelon0117.aicraft.network.ProviderAdmin;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import java.util.Arrays;
import java.util.List;

/** Operator-only editor. Credentials never become widget text or command arguments. */
public final class ProviderScreen extends Screen {
    private static final List<String> FORMATS = List.of("json_object","json_schema","prompt");
    private static final int LIGHT = 0xffe6f4f6, TEAL = 0xff67e5c4, MUTED = 0xffadbed1, WARN = 0xffffc183;
    private final JsonObject reply;
    private final JsonArray profiles;
    private final String active;
    private final String server;
    private int index, left, top, panelHeight;
    private boolean compactWarning;
    private EditBox address, model;
    private Button paste, delete, apply, restore, format, protocol;
    private String secret = "", message = "";
    private String endpointAtPaste = "";
    private boolean chat, confirm, busy;
    private int mode, delay = 16, color = MUTED;

    private ProviderScreen(JsonObject data, String server) {
        super(Component.literal("AICraft  /  Ключи API"));
        reply = data;
        profiles = data.getAsJsonArray("profiles");
        active = data.get("active").getAsString();
        this.server = server;
        for (int i=0; i<profiles.size(); i++)
            if (active.equals(profiles.get(i).getAsJsonObject().get("id").getAsString())) index=i;
        switch (data.get("status").getAsString()) {
            case "saved" -> status("Профиль включён. Проверьте генерацию.", TEAL);
            case "remove" -> status("Ключ удалён с сервера.", TEAL);
            case "default" -> status("Включены настройки из файла сервера.", TEAL);
            case "need_key" -> status("Для этого адреса нужен новый ключ.", WARN);
            case "ready" -> status("Изменения действуют для всего сервера.", MUTED);
            default -> status("Ошибка. Проверьте поля и откройте меню заново.", WARN);
        }
    }

    private static boolean trusted(String address) {
        String list = System.getProperty("aicraft.apiServers","") + ","
                + System.getProperty("aicraft.trustedModuleServers","");
        return !address.isBlank() && Arrays.stream(list.split(",")).map(String::strip)
                .anyMatch(address::equalsIgnoreCase);
    }

    public static void receive(String json) {
        Minecraft mc = Minecraft.getInstance();
        var current = mc.getCurrentServer();
        if (mc.player == null || current == null) return;
        if (!trusted(current.ip)) {
            mc.player.displayClientMessage(Component.literal(
                    "AICraft: для меню добавьте адрес своего сервера в -Daicraft.apiServers в параметрах Java."), false);
            return;
        }
        try {
            var data = JsonParser.parseString(json).getAsJsonObject();
            if (!data.has("error")) {
                if (!"ready".equals(data.get("status").getAsString()) && !(mc.screen instanceof ProviderScreen)) return;
                mc.setScreen(new ProviderScreen(data,current.ip));
                return;
            }
        } catch (RuntimeException ignored) { }
        if (mc.screen instanceof ProviderScreen) mc.setScreen(null);
        mc.player.displayClientMessage(Component.literal("AICraft: служба ключей недоступна. Проверьте aicraft-items."), false);
    }

    private JsonObject row() { return profiles.get(index).getAsJsonObject(); }
    private String field(String key) { return row().get(key).getAsString(); }
    private boolean saved() { return row().get("saved").getAsBoolean(); }
    private static String label(String id) {
        return switch (id) {
            case "openai" -> "OpenAI";
            case "deepseek" -> "DeepSeek";
            case "qwen" -> "Qwen";
            case "glm" -> "GLM / Z.AI";
            case "custom1" -> "Свой API 1";
            case "custom2" -> "Свой API 2";
            case "default" -> "Файл сервера";
            default -> "Не выбран";
        };
    }

    private void status(String text, int tint) { message = text; color = tint; }

    private int yAt(int position) { return top + position * panelHeight / 232; }

    private Button button(int x, int y, int w, String caption, Runnable click) {
        return addRenderableWidget(Button.builder(Component.literal(caption), b -> click.run())
                .bounds(left+x,yAt(y),w,18*panelHeight/232).build());
    }

    private EditBox input(int y, int max, String caption, String value, boolean editable) {
        var box = new EditBox(font,left+72,yAt(y),226,17*panelHeight/232,Component.literal(caption));
        box.setMaxLength(max);
        box.setFilter(v -> !v.strip().startsWith("sk-") && !v.strip().startsWith("Bearer ")
                && (secret.isEmpty() || !v.contains(secret)));
        box.setValue(value);
        box.moveCursorToStart(false);
        box.setEditable(editable);
        box.setTextColorUneditable(MUTED);
        box.setTooltip(Tooltip.create(Component.literal(caption)));
        return addRenderableWidget(box);
    }

    @Override protected void init() {
        left = (width-310)/2;
        panelHeight = Math.min(height,232);
        top = (height-panelHeight)/2;
        compactWarning = width<310 || height<176;
        if (compactWarning) {
            addRenderableWidget(Button.builder(Component.literal("Закрыть"),b -> onClose())
                    .bounds(width/2-45,height/2+12,90,18).build());
            return;
        }
        String id = field("id");
        boolean custom = id.startsWith("custom");
        secret = "";
        confirm = false;
        chat = field("api_protocol").equals("chat_completions");
        mode = Math.max(0, FORMATS.indexOf(field("chat_format")));
        button(270,7,28,"×",this::onClose);
        button(12,40,26,"<",() -> select(-1));
        button(272,40,26,">",() -> select(1));
        address = input(64,512,"Базовый адрес HTTPS без /chat/completions или /responses",
                address==null ? field("api_base") : address.getValue(),custom || id.equals("qwen"));
        model = input(86,160,"Точное имя модели из кабинета провайдера",model==null ? field("model") : model.getValue(),true);
        paste = button(72,108,226,"",this::pasteSecret);
        paste.setTooltip(Tooltip.create(Component.literal("Скопируйте ключ у провайдера и нажмите сюда. Ключ останется скрыт.")));
        protocol = button(12,132,142,"",() -> { chat=!chat; labels(); });
        protocol.active = custom;
        format = button(158,132,140,"",() -> { mode=(mode+1)%FORMATS.size(); labels(); });
        format.setTooltip(Tooltip.create(Component.literal("Режим JSON. Если сервис не понимает response_format, выберите «По инструкции».")));
        apply = button(12,173,191,"Сохранить и включить",() -> send("save"));
        delete = button(207,173,91,"Удалить",() -> {
            if (confirm) send("remove");
            else {
                confirm = true;
                delete.setMessage(Component.literal("Да, удалить"));
                status("Удалить этот ключ с сервера?",WARN);
            }
        });
        restore = button(12,198,191,"Включить профиль из файла",() -> send("default"));
        restore.setTooltip(Tooltip.create(Component.literal("Доступно, если ключ задан в настройках установки.")));
        button(207,198,91,"Закрыть",this::onClose);
        labels();
        enabled();
    }

    private void labels() {
        paste.setMessage(Component.literal(!secret.isEmpty() ? "Ключ вставлен  •  Сбросить" :
                saved() ? "Ключ сохранён  •  Заменить" : "Вставить ключ из буфера"));
        protocol.setMessage(Component.literal(chat ? "Chat Completions" : "Responses"));
        format.setMessage(Component.literal(!chat ? "Строгий JSON" : switch(mode) {
            case 1 -> "JSON Schema";
            case 2 -> "По инструкции";
            default -> "JSON Object";
        }));
        format.active = chat;
    }

    private void pasteSecret() {
        if (busy) return;
        if (secret.isEmpty()) {
            String value = minecraft.keyboardHandler.getClipboard().strip();
            if (!value.matches("[A-Za-z0-9._~+/-]{16,512}={0,2}")) {
                status("Скопируйте API-ключ в буфер обмена.",WARN);
                return;
            }
            secret = value;
            endpointAtPaste = address.getValue().strip();
            status("Проверьте адрес перед сохранением ключа.",WARN);
        } else {
            secret = "";
            status("Вставка отменена.",MUTED);
        }
        labels();
    }

    private void select(int delta) {
        if (busy) return;
        index = Math.floorMod(index+delta,profiles.size());
        address = model = null;
        status("Профиль включится после сохранения.",MUTED);
        rebuildWidgets();
    }

    private void enabled() {
        if (compactWarning) return;
        apply.active = delay==0 && !busy;
        delete.active = apply.active && saved();
        restore.active = apply.active && reply.get("has_default").getAsBoolean() && !active.equals("default");
    }

    @Override public void tick() {
        super.tick();
        if (delay>0 && --delay==0 && busy) status("Нет ответа. Откройте /aicraftapi заново.",WARN);
        enabled();
    }

    private void send(String operation) {
        if (busy || delay>0 || minecraft.getCurrentServer()==null ||
                !server.equals(minecraft.getCurrentServer().ip) || !trusted(server)) return;
        var body = new JsonObject();
        body.addProperty("op",operation);
        body.addProperty("id",operation.equals("default") ? "default" : field("id"));
        if (operation.equals("save")) {
            String base = address.getValue().strip().replaceFirst("/+$","");
            String name = model.getValue().strip();
            if (!base.startsWith("https://") || !name.matches("[A-Za-z0-9_][A-Za-z0-9_.:/@+-]{0,159}") ||
                    name.startsWith("sk-") || (!secret.isEmpty() && (base.contains(secret) || name.contains(secret)))) {
                status("Проверьте HTTPS-адрес и название модели.",WARN);
                return;
            }
            if (secret.isEmpty() ? !saved() || !base.equals(field("api_base")) :
                    !address.getValue().strip().equals(endpointAtPaste)) {
                secret = "";
                labels();
                status("Укажите адрес и заново вставьте ключ.",WARN);
                return;
            }
            var fields = new JsonObject();
            fields.addProperty("api_base",base);
            fields.addProperty("model",name);
            fields.addProperty("api_protocol",chat ? "chat_completions" : "responses");
            fields.addProperty("chat_format",FORMATS.get(mode));
            fields.addProperty("chat_thinking",field("chat_thinking"));
            fields.addProperty("chat_token_limit",field("chat_token_limit"));
            body.add("fields",fields);
            body.addProperty("key",secret);
        }
        try {
            var packet = new JsonObject();
            packet.addProperty("action","update");
            packet.addProperty("ciphertext",ProviderEnvelope.seal(reply.get("public").getAsString(),
                    reply.get("challenge").getAsString(),body.toString()));
            busy = true;
            delay = 400;
            enabled();
            status("Сохраняю…",MUTED);
            ProviderAdmin.send(packet.toString());
        } catch (Exception ignored) {
            status("Ошибка шифрования. Ключ не отправлен.",WARN);
        } finally {
            secret = "";
            labels();
        }
    }

    @Override public void removed() { secret = ""; super.removed(); }
    @Override public boolean isPauseScreen() { return false; }

    @Override public void renderBackground(GuiGraphics g, int x, int y, float partial) {
        super.renderBackground(g,x,y,partial);
        if (compactWarning) {
            g.drawCenteredString(font,"Уменьшите масштаб интерфейса",width/2,height/2-10,WARN);
            return;
        }
        g.fill(left,top,left+310,top+panelHeight,0xfa121e2c);
        g.fill(left,top,left+310,top+2,TEAL);
        g.drawString(font,title,left+12,yAt(9),LIGHT,false);
        String current = active.equals("off") ? "API выключен" : "Активен • "+label(active);
        g.drawString(font,current,left+262-font.width(current),yAt(9),TEAL,false);
        g.drawString(font,font.plainSubstrByWidth("Сервер "+server,280),left+12,yAt(24),MUTED,false);
        g.drawCenteredString(font,label(field("id"))+"  ("+(index+1)+"/"+profiles.size()+")",left+155,yAt(44),LIGHT);
        g.drawString(font,"Адрес",left+12,yAt(68),MUTED,false);
        g.drawString(font,"Модель",left+12,yAt(90),MUTED,false);
        g.drawString(font,"API-ключ",left+12,yAt(112),MUTED,false);
        g.drawCenteredString(font,font.plainSubstrByWidth(message,290),left+155,yAt(156),color);
    }
}
