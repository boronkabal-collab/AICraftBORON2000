package com.watermelon0117.aicraft.common;

import com.google.gson.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.time.Instant;
import java.util.*;

/** One user's view of the engineering queue. Only a three-row page is materialized.
 * History files contain numeric milestones and enumerated states, never public prose.
 * All client-facing descriptions come from this fixed vocabulary. */
final class EngineeringHistory {
    private static final Set<String> ACTIVE = Set.of("pending","retry_pending","claimed","running",
            "processing","awaiting_user","awaiting_game","stopping");
    private record Row(String id, String name, String item, String phase, int progress,
                       long created, long claimed, long ended, boolean duplicate, boolean userStop) {}
    private final String owner;
    private final List<Row> current = new ArrayList<>(), past = new ArrayList<>();

    EngineeringHistory(UUID owner) { this.owner = owner.toString(); }

    static int bytes(JsonElement json) { return json.toString().getBytes(StandardCharsets.UTF_8).length; }

    private static String get(JsonObject o, String key) {
        var v = o.get(key);
        return v != null && v.isJsonPrimitive() ? v.getAsString() : "";
    }

    private static long timestamp(String raw) {
        try { return Instant.parse(raw).getEpochSecond(); }
        catch (RuntimeException e) { return 0; }
    }

    private static long number(JsonObject o, String key, long fallback) {
        try { return Long.parseLong(get(o,key)); }
        catch (NumberFormatException e) { return fallback; }
    }

    private static JsonObject read(Path path) {
        try {
            if (!Files.isSymbolicLink(path.getParent()) && Files.isRegularFile(path,LinkOption.NOFOLLOW_LINKS)
                    && Files.size(path) <= 16384) {
                try (var in = Files.newInputStream(path,LinkOption.NOFOLLOW_LINKS)) {
                    byte[] data = in.readNBytes(16385);
                    if (data.length <= 16384)
                        return JsonParser.parseString(new String(data,StandardCharsets.UTF_8)).getAsJsonObject();
                }
            }
        } catch (Exception ignored) { /* An incomplete history must not hide a job. */ }
        return new JsonObject();
    }

    static String phase(JsonObject req, JsonObject phases) {
        String raw = get(req,"status"), worker = get(phases,get(req,"request_id"));
        if ("true".equals(get(req,"operator_cancelled"))) return "cancelled";
        if (Set.of("runtime_error","unloaded").contains(raw)) return raw;
        // A provisional load may mark a request completed before testing is finished.
        if (ACTIVE.contains(worker)) return worker;
        if ("completed_partial".equals(worker) || "completed_partial".equals(get(req,"completion_status")))
            return "completed_partial";
        if (!worker.isEmpty()) return worker;
        if ("completed".equals(raw) && ("false".equals(get(req,"full_acceptance")) ||
                "incomplete".equals(get(req,"gameplay_status")))) return "completed_partial";
        return raw;
    }

    private static String state(String phase) {
        return switch (phase) {
            case "completed", "verified" -> "done";
            case "completed_partial" -> "partial";
            case "rejected" -> "rejected";
            case "cancelled" -> "stopped";
            case "failed", "needs_attention", "unloaded", "runtime_error" -> "failed";
            default -> ACTIVE.contains(phase) ? phase : "";
        };
    }

    void add(JsonObject req, String phase, int progress, long modified) {
        String id = get(req,"request_id");
        if (!owner.equals(get(req,"requester_uuid")) || !id.matches("[0-9a-f]{24}")
                || !"1".equals(get(req,"schema_version")) || !"add_item_mechanic".equals(get(req,"action"))
                || "true".equals(get(req,"operator_admin")) || state(phase).isEmpty()) return;
        String name = get(req,"item_name").replaceAll("[\\p{Cc}\\p{Cf}§]", " ").strip();
        if (name.isBlank()) name = "Предмет";
        if (name.codePointCount(0,name.length()) > 90) name = name.substring(0,name.offsetByCodePoints(0,90));
        String item = get(req,"generated_item_id");
        if (!item.matches("[a-zA-Z0-9._:/-]{1,128}")) item = "";
        long created = timestamp(get(req,"created_at")), claimed = timestamp(get(req,"claimed_at"));
        long ended = Math.max(timestamp(get(req,"rejected_at")),Math.max(timestamp(get(req,"completed_at")),
                timestamp(get(req,"finished_at"))));
        boolean live = ACTIVE.contains(phase);
        (live ? current : past).add(new Row(id,name,item,phase,progress,created,claimed,
                live ? 0 : ended > 0 ? ended : modified,req.has("duplicate_of"),"true".equals(get(req,"operator_cancelled"))));
    }

    private static int step(int n) {
        return n < 0 ? -1 : n < 10 ? 0 : n < 35 ? 1 : n < 45 ? 2 : n < 60 ? 3 :
                n < 65 ? 4 : n < 85 ? 5 : n < 90 ? 6 : n < 95 ? 7 : 8;
    }

    private static String reason(String code, Row row) {
        if (row.duplicate) return "Такая заявка уже существует.";
        if ("runtime_error".equals(row.phase)) return "Ошибка при работе механики.";
        if ("unloaded".equals(row.phase)) return "Модуль выгружен с сервера.";
        return switch (code) {
            case "player_stop" -> "Остановлено по твоему запросу.";
            case "safety_review" -> "Проверка безопасности не пройдена.";
            case "artifact_mismatch" -> "Сборка отличается от проверенной.";
            case "superseded" -> "У предмета уже есть более новая версия.";
            case "approval_required" -> "Не получено подтверждение проверки.";
            case "delivery_timeout" -> "Истекло время ожидания выдачи.";
            case "client_offline" -> "Клиент отключился до конца проверки.";
            case "report_missing" -> "Отчёт о тесте не пришёл вовремя.";
            case "report_invalid" -> "Не удалось подтвердить отчёт о тесте.";
            case "fixture_retries_exhausted" -> "Тестовый мир не готов после повторов.";
            case "variant_limit" -> "Исчерпан лимит вариантов механики.";
            case "time_limit" -> "Истекло время выполнения заявки.";
            case "repair_budget_exhausted" -> "Исчерпаны попытки исправления.";
            case "implementation_failure" -> "Не удалось реализовать механику.";
            default -> switch (row.phase) {
                case "cancelled" -> row.userStop ? "Остановлено администратором." : "Заявка отменена. Причина не указана.";
                case "rejected" -> "Заявка не прошла проверку.";
                case "completed_partial" -> "Подтверждена только часть проверок.";
                default -> "Нет подтверждения успешного выполнения.";
            };
        };
    }

    private static String message(String phase, int progress) {
        return switch (phase) {
            case "pending" -> "Заявка добавлена в очередь.";
            case "claimed" -> "Агент принял заявку.";
            case "retry_pending" -> "В очереди на повторную попытку.";
            case "awaiting_user" -> "Ожидается ответ игрока.";
            case "awaiting_game" -> "Ожидается ответ игры.";
            case "stopping" -> "Запрошена остановка.";
            case "verified", "completed" -> "Заявка выполнена.";
            default -> switch (progress) {
                case 10 -> "Начата работа над заданием.";
                case 20 -> "Подготовлено краткое описание.";
                case 25 -> "Требования к механике записаны.";
                case 35 -> "Подготовлен концепт.";
                case 45 -> "Создан код механики.";
                case 60 -> "Модуль собран.";
                case 65 -> "Вариант передан на проверку.";
                case 70 -> "Игровой тест пройден.";
                case 80 -> "Игровая механика проверена.";
                case 85 -> "Управление проверено.";
                case 90 -> "Проверка графики пройдена.";
                case 95 -> "Выпуск принят.";
                default -> "Обновлён этап заявки.";
            };
        };
    }

    private static void event(JsonArray list,long at,int step,String text,String type) {
        JsonObject e = new JsonObject();
        e.addProperty("at",at > 0 ? at : -1);
        e.addProperty("step",step);
        e.addProperty("text",text);
        e.addProperty("type",type);
        if (list.isEmpty() || !list.get(list.size()-1).equals(e)) list.add(e);
    }

    private JsonObject materialize(Path root, Row row) {
        var history = read(root.resolve("ui-history").resolve(row.id+".json"));
        if (!owner.equals(get(history,"owner")) || !row.id.equals(get(history,"request_id")))
            history = new JsonObject();
        String phase = row.phase, status = state(phase);
        boolean live = ACTIVE.contains(phase);
        boolean matching = phase.equals(get(history,"phase"));
        int p = row.progress;
        if (!live || phase.equals("stopping")) {
            int old = (int)Math.clamp(number(history,"progress",-1),-1,100);
            if (old >= 0 && old < 100) p = old;
        }
        String code = matching ? get(history,"reason") : "";
        if ("cancelled".equals(phase) && code.isBlank()) {
            var stop = read(root.resolve("stop-requests").resolve(row.id+".json"));
            if (row.id.equals(get(stop,"request_id")) && owner.equals(get(stop,"requester_uuid"))
                    && "player_stop".equals(get(stop,"reason"))) code = "player_stop";
        }
        if ("done".equals(status)) p = 100;
        int stage = step(p);
        if (phase.equals("runtime_error") || phase.equals("unloaded")) stage = 8;
        String reason = live || status.equals("done") ? "" : reason(code,row);
        JsonArray events = new JsonArray();
        if (row.created > 0) event(events,row.created,0,message("pending",0),"live");
        if (row.claimed > 0) event(events,row.claimed,0,message("claimed",5),"live");
        long ended = row.ended;
        if (history.get("events") instanceof JsonArray values) {
            for (int i = Math.max(0,values.size()-48); i < values.size(); i++) {
                if (!(values.get(i) instanceof JsonObject e)) continue;
                long at = number(e,"at",0), n = number(e,"progress",-1);
                String observed = get(e,"phase");
                if (at <= 0 || at < row.created || n < -1 || n > 100) continue;
                if (!ACTIVE.contains(observed)) {
                    if (phase.equals(observed) && matching) ended=at;
                    continue;
                }
                if (observed.equals("claimed") && row.claimed > 0) continue;
                if (observed.equals("pending") && row.created > 0) continue;
                event(events,at,step((int)n),message(observed,(int)n),observed.equals("stopping")?"stopping":"live");
            }
        }
        if (!live) event(events,ended,stage,reason.isEmpty()?message(phase,p):reason,status);
        else if (events.isEmpty() || !matching && !phase.equals("pending") && !phase.equals("claimed"))
            event(events,0,stage,message(phase,p),phase.equals("stopping")?"stopping":"live");
        var job = new JsonObject();
        job.addProperty("request_id",row.id);
        job.addProperty("name",row.name);
        job.addProperty("item",row.item);
        job.addProperty("phase",status);
        job.addProperty("step",stage);
        job.addProperty("progress",Math.clamp(p,0,100));
        job.addProperty("reason",reason);
        job.add("events",events);
        return job;
    }

    int attach(Path root,int requested,JsonObject data) {
        past.sort(Comparator.comparingLong(Row::ended).reversed().thenComparing(Row::id));
        int size = current.size()+past.size();
        int page = Math.clamp(requested,0,Math.max(0,(size-1)/3));
        JsonArray jobs = new JsonArray();
        for (int i=page*3;i<Math.min(size,page*3+3);i++) {
            var row = i<current.size()?current.get(i):past.get(i-current.size());
            var job = materialize(root,row);
            // Bound the complete UTF-8 frame, including public Tab entries and legacy jobs.
            var log = job.getAsJsonArray("events");
            while (log.size()>1 && bytes(job)>4900) log.remove(0);
            jobs.add(job);
        }
        data.add("journal_jobs",jobs);
        data.addProperty("journal_page",page);
        data.addProperty("journal_total",size);
        return page;
    }
}
