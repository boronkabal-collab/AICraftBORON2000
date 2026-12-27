package com.watermelon0117.aicraft.client.preview;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.mojang.math.Axis;
import com.watermelon0117.aicraft.client.EngineeringPlayerList;
import com.watermelon0117.aicraft.common.SpecialItemManager;

import java.time.Instant;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.function.Consumer;
import java.util.function.IntConsumer;
import java.util.regex.Pattern;

import static com.watermelon0117.aicraft.client.preview.Ui.*;

/** Private server timelines, with an observation-only fallback for legacy servers. */
final class Journal {
    private static final String[] STAGES = {"Очередь","Задание","Концепт","Код","Сборка","Тесты","Управление","Графика","Выпуск"};
    private static final String[] HEADINGS = {"В очереди","Разбор задания","Разработка идеи","Создание механики",
            "Сборка модуля","Игровые тесты","Проверка управления","Проверка графики","Публикация"};
    private static final String[] HELP = {
            "Ожидание свободного места.", "Действия и ограничения предмета.", "Выбор механики для предмета.",
            "Создание кода механики.", "Сборка модуля.", "Испытания в тестовом мире.",
            "Проверка действий игрока.", "Проверка внешнего вида и эффектов.", "Загрузка одобренной версии."
    };
    private static final int AMBER = 0xffffce79, DIM = 0xff8598ad, INK = 0xff0a1422, RULE = 0xff344552;
    private static final DateTimeFormatter HMS = DateTimeFormatter.ofPattern("HH:mm:ss");
    private static final Pattern ID = Pattern.compile("[0-9a-f]{24}");
    private static final Pattern CONTROL = Pattern.compile("[\\p{Cc}\\p{Cf}§]");
    private static final int MAX_EVENTS = 96;

    private enum State {
        LIVE(AMBER, "В работе"), STOPPING(AMBER, "Остановка"), STOPPED(RED, "Остановлена"),
        FAILED(RED, "Ошибка"), REJECTED(RED, "Отклонена"), DONE(MINT, "Готово"),
        PARTIAL(AMBER, "Частично"), LATER(DIM, "Впереди");
        final int color;
        final String label;
        State(int color, String label) { this.color = color; this.label = label; }

        boolean failed() { return this == STOPPED || this == FAILED || this == REJECTED; }

        static State forPhase(String phase) {
            return switch (phase) {
                case "pending", "retry_pending", "claimed", "running", "processing", "awaiting_game",
                     "awaiting_user", "live" -> LIVE;
                case "stopping" -> STOPPING;
                case "done" -> DONE;
                case "partial" -> PARTIAL;
                case "stopped" -> STOPPED;
                case "failed" -> FAILED;
                case "rejected" -> REJECTED;
                default -> null;
            };
        }
    }

    private record Entry(String at, int step, String message, State state) {}
    private record ServerEvent(long at, int step, String text, State type) {}
    private record Milestone(int second, int step, int percent, String message) {}
    private static final Milestone[] SAMPLE = {
            new Milestone(0,0,0,"Заявка принята в очередь."),
            new Milestone(1,0,5,"Появилось свободное место."),
            new Milestone(2,1,10,"Начался разбор задания."),
            new Milestone(3,1,20,"Выделены действия предмета."),
            new Milestone(4,1,25,"Условия работы определены."),
            new Milestone(5,2,25,"Начался подбор механики."),
            new Milestone(7,2,35,"Концепт готов."),
            new Milestone(8,3,35,"Началось создание механики."),
            new Milestone(11,3,45,"Код механики готов."),
            new Milestone(12,4,45,"Началась сборка модуля."),
            new Milestone(14,4,60,"Модуль собран."),
            new Milestone(15,5,65,"Вариант для проверки выбран."),
            new Milestone(16,5,65,"Начался тест с виртуальным игроком."),
            new Milestone(18,5,70,"Первое испытание пройдено."),
            new Milestone(19,5,80,"Игровые тесты пройдены."),
            new Milestone(20,6,80,"Проверяем управление."),
            new Milestone(21,6,85,"Управление работает."),
            new Milestone(22,7,85,"Проверяем графику."),
            new Milestone(24,7,90,"Графика проверена."),
            new Milestone(25,8,95,"Версия одобрена к выпуску."),
            new Milestone(27,8,100,"Механика загружена в игру.")
    };

    private static final class Job {
        final String id, name;
        final int icon;
        final List<Entry> events = new ArrayList<>();
        int step, percent = -1, next;
        String phase = "", reason = "", item = "";
        boolean serverHistory;
        State state = State.LIVE;
        long started, stopRequested;
        LocalTime base;

        Job(String id, String name, int icon) {
            this.id = id;
            this.name = name;
            this.icon = icon;
        }

        void record(LocalTime at, String message, State type) {
            events.add(new Entry(HMS.format(at), step, message, type));
            if (events.size() > MAX_EVENTS) events.removeFirst();
        }

        State at(int i) {
            if (i < step || state == State.DONE) return State.DONE;
            return i == step ? state : State.LATER;
        }

        void icon(Ui u, int x, int y, int size) {
            // Look up an existing stack, never deserialize NBT or load a texture from this packet.
            if (!item.isEmpty()) {
                var existing = SpecialItemManager.findCanonical(item);
                if (existing != null && !existing.isEmpty()) {
                    u.item(existing, x, y, size);
                    return;
                }
            }
            u.sprite(icon, x, y, size);
        }

        void simulate(int seconds, int speed) {
            while (next < SAMPLE.length && SAMPLE[next].second * speed <= seconds && state == State.LIVE) {
                Milestone m = SAMPLE[next++];
                step = m.step;
                percent = m.percent;
                if (percent == 100) state = State.DONE;
                record(base.plusSeconds(m.second * speed), m.message, state);
            }
        }

        void observe(String phase, int value) {
            if (serverHistory) {
                serverHistory = false;
                events.clear();
                reason = "";
                item = "";
                percent = -1;
            }
            if (percent == value && this.phase.equals(phase)) return;
            this.phase = phase;
            percent = value;
            state = "stopping".equals(phase) ? State.STOPPING : State.LIVE;
            // Last public milestone only. No extrapolation from elapsed time or missing rows.
            step = value < 10 ? 0 : value < 35 ? 1 : value < 45 ? 2 : value < 60 ? 3 :
                    value < 65 ? 4 : value < 85 ? 5 : value < 90 ? 6 : value < 95 ? 7 : 8;
            record(LocalTime.now(), status() + "  ·  " + percent + "%", state);
        }

        void snapshot(JsonObject row, String phase, State state, int value) {
            this.phase = phase;
            this.state = state;
            serverHistory = true;
            percent = value;
            step = stage(row);
            reason = clean(row, "reason", 144);
            item = field(row, "item");
            if (item.length() > 128 || CONTROL.matcher(item).find()) item = "";
            if (state != State.LIVE) stopRequested = 0;
            // Each packet contains a fresh, bounded history. Never merge by display time
            // because several steps can finish in the same second.
            events.clear();
            if (row.get("events") instanceof JsonArray history) {
                var seen = new HashSet<ServerEvent>();
                for (int i = Math.max(0, history.size() - MAX_EVENTS); i < history.size(); i++) {
                    if (!(history.get(i) instanceof JsonObject event)) continue;
                    State type = State.forPhase(field(event, "type"));
                    String text = clean(event, "text", 144);
                    if (type == null || text.isEmpty()) continue;
                    long at = epoch(event);
                    int index = stage(event);
                    if (!seen.add(new ServerEvent(at, index, text, type))) continue;
                    String time = at < 0 ? "—" : HMS.format(Instant.ofEpochSecond(at).atZone(ZoneId.systemDefault()));
                    events.add(new Entry(time, index, text, type));
                }
            }
            if (state.failed() && reason.isBlank()) {
                reason = events.reversed().stream().filter(e -> e.state.failed() && e.step == step)
                        .map(Entry::message).findFirst().orElse("Сервер не сообщил причину.");
            }
        }

        String failureText() {
            if (serverHistory) return reason;
            return events.isEmpty() ? "Причина неизвестна." : events.getLast().message;
        }

        String status() {
            if (state != State.LIVE) return state.label;
            return switch (phase) {
                case "pending" -> "В очереди";
                case "retry_pending" -> "Ждёт повтора";
                case "claimed" -> "Заявка принята";
                case "awaiting_game" -> "Ожидание игры";
                case "awaiting_user" -> "Ждёт ответа";
                case "running", "processing" -> "В работе";
                case "" -> step < 0 ? state.label : HEADINGS[step];
                default -> "Активная заявка";
            };
        }
    }

    private final boolean demo;
    private final List<Job> samples = new ArrayList<>();
    private final LinkedHashMap<String, Job> observed = new LinkedHashMap<>(16, .75f, true);
    private final List<Job> livePage = new ArrayList<>(3);
    private JsonArray lastPacket;
    private Job selected, confirming;
    private int page, logPage, filter = -1;

    Journal(boolean demo) {
        this.demo = demo;
        if (demo) {
            Job bow = example("Лук северного ветра", 4, LocalTime.of(19,39,4), 96, 6);
            bow.record(bow.base.plusSeconds(139), "Ждём отчёт тестового сервера.", State.STOPPING);
            bow.state = State.STOPPED;
            bow.record(bow.base.plusSeconds(194), "Отчёт о тесте не пришёл вовремя.", State.STOPPED);
            example("Посох отзвуков", 2, LocalTime.of(19,38,53), 96, 12);
            example("Фонарь углей", 3, LocalTime.of(19,32,19), 189, 7);
            select(bow);
        }
    }

    private Job example(String name, int icon, LocalTime start, int duration, int speed) {
        Job j = new Job("", name, icon);
        j.base = start;
        j.simulate(duration, speed);
        samples.add(j);
        return j;
    }

    void submitted(String itemName) {
        if (!demo) {
            selected = confirming = null;
            pick(-1);
            return;
        }
        Job j = new Job("", itemName, switch (itemName) {
            case "Лук северного ветра" -> 4;
            case "Посох отзвуков" -> 2;
            case "Фонарь углей" -> 3;
            case "Клинок прилива" -> 0;
            case "Реактивные ботинки" -> 1;
            default -> 24;
        });
        j.base = LocalTime.now();
        j.started = System.nanoTime();
        j.simulate(0, 1);
        samples.addFirst(j);
        page = 0;
        select(j);
    }

    int count() {
        return demo ? samples.size() : Math.clamp(EngineeringPlayerList.jobTotal, 0, 30_003);
    }

    private List<Job> visibleJobs() {
        if (demo) {
            long now = System.nanoTime();
            for (Job j : samples) {
                if (j.started != 0 && j.state == State.LIVE) j.simulate((int)((now - j.started) / 1_000_000_000L), 1);
                if (j.state == State.STOPPING && now - j.stopRequested >= 1_100_000_000L) {
                    j.state = State.STOPPED;
                    j.record(LocalTime.now(), "Ты остановил заявку.", State.STOPPED);
                }
            }
            return samples.subList(page * 3, Math.min(page * 3 + 3, samples.size()));
        }
        page = Math.clamp(EngineeringPlayerList.jobPage, 0, Math.max(0, (count() - 1) / 3));
        JsonArray packet = EngineeringPlayerList.ownJobs;
        if (packet == lastPacket) return livePage;
        lastPacket = packet;
        livePage.clear();
        if (packet != null) for (JsonElement element : packet) {
            if (livePage.size() == 3) break;
            if (!element.isJsonObject()) continue;
            JsonObject row = element.getAsJsonObject();
            String id = field(row, "request_id");
            String name = clean(row, "name", 100);
            String phase = field(row, "phase");
            State state = State.forPhase(phase);
            if (!ID.matcher(id).matches() || state == null || name.isBlank()) continue;
            int progress;
            try { progress = Integer.parseInt(field(row, "progress")); }
            catch (NumberFormatException invalid) { continue; }
            if (progress < 0 || progress > 100) continue;
            Job j = observed.computeIfAbsent(id, key -> new Job(key, name, 24));
            if (observed.size() > 64) observed.pollFirstEntry();
            if (livePage.contains(j)) continue;
            if (row.has("step") || row.has("reason") || row.has("events") ||
                    (state != State.LIVE && state != State.STOPPING)) {
                j.snapshot(row, phase, state, progress);
            } else {
                j.observe(phase, progress);
            }
            livePage.add(j);
        }
        return livePage;
    }

    private static String field(JsonObject row, String key) {
        JsonElement value = row.get(key);
        return value != null && value.isJsonPrimitive() ? value.getAsString() : "";
    }

    private static String clean(JsonObject row, String key, int limit) {
        String value = CONTROL.matcher(field(row, key)).replaceAll(" ").strip();
        return value.length() <= limit ? value : value.substring(0, limit - 1) + "…";
    }

    private static int stage(JsonObject row) {
        try {
            int n = Integer.parseInt(field(row, "step"));
            return n >= 0 && n < STAGES.length ? n : -1;
        } catch (NumberFormatException ignored) {
            return -1;
        }
    }

    private static long epoch(JsonObject row) {
        try {
            double stamp = Double.parseDouble(field(row, "at"));
            return stamp > 0 && stamp <= 253402300799L ? (long) stamp : -1;
        } catch (NumberFormatException ignored) {
            return -1;
        }
    }

    private void select(Job j) {
        selected = j;
        pick(-1);
    }

    private void pick(int step) {
        filter = filter == step ? -1 : step;
        logPage = 0;
    }

    boolean escape() {
        if (confirming != null) { confirming = null; return true; }
        if (filter != -1) { pick(-1); return true; }
        return false;
    }

    private void stop(Job j, Consumer<String> send) {
        confirming = null;
        if (!visibleJobs().contains(j) || j.state != State.LIVE) return;
        select(j);
        if (!demo) send.accept("@engineering-stop:" + j.id);
        else j.state = State.STOPPING;
        j.stopRequested = System.nanoTime();
        if (!j.serverHistory) j.record(LocalTime.now(), "Запрошена остановка.", State.STOPPING);
    }

    void draw(Ui u, Consumer<String> send) {
        List<Job> rows = visibleJobs();
        if (confirming != null && (!rows.contains(confirming) || confirming.state != State.LIVE)) confirming = null;
        if (rows.isEmpty()) {
            selected = null;
            u.sprite(24, 234, 133, 44);
            u.center("Нет заявок", 256, 193, 330, CREAM);
            u.center("Отправь пожелание на вкладке «Новая заявка».", 256, 210, 385, MID);
            return;
        }
        if (!rows.contains(selected)) select(rows.getFirst());
        Job j = selected;
        j.icon(u, 15, 50, 39);
        u.title(j.name, 64, 56, 205, CREAM);
        String subtitle = j.state.failed() ? j.status() + "  ·  " + (j.step < 0 ? "Этап неизвестен" : HEADINGS[j.step]) :
                j.state == State.DONE ? "Механика обновлена" : j.state == State.PARTIAL ? "Выполнена частично" : j.status();
        boolean noStage = j.state.failed() && j.step < 0;
        if (noStage) glyph(u, 69, 81, CROSS, RED);
        u.text(subtitle, noStage ? 79 : 64, 77, noStage ? 153 : 168, j.state.color);
        u.center(j.step < 0 ? "—" : j.percent + "%", 256, 77, 32, j.state.color);
        u.center("Нажми на этап, чтобы открыть журнал", 391, 83, 208, MID);
        int hovered = track(u, j);
        u.fill(4, 150, 504, 1, 0xff93774c);
        u.fill(175, 151, 330, 178, 0xff101c29);
        u.fill(174, 151, 1, 178, 0xff745e40);
        diamond(u, 174, 150, 3, GOLD);
        diamond(u, 174, 150, 2, INK);
        int mini = list(u, rows, send);
        log(u, j);
        boolean unknownHover = noStage && u.over(60, 72, 179, 18);
        if (confirming != null || hovered >= 0 || mini >= 0 || unknownHover) {
            u.g.pose().pushPose();
            u.g.pose().translate(0, 0, 320);
            if (confirming != null) confirm(u, confirming, send);
            else if (mini >= 0) {
                Job row = rows.get(mini);
                int y = 182 + mini * 47;
                u.box(179, y, 317, 41, INK, RED);
                u.text(row.name + "  ·  " + (row.step < 0 ? "Этап неизвестен" : STAGES[row.step]), 188, y + 8, 297, CREAM);
                u.text(row.failureText(), 188, y + 23, 297, RED);
            }
            else if (unknownHover) failureTip(u, j, -1);
            else tooltip(u, j, hovered);
            u.g.pose().popPose();
        }
    }

    private static void pages(Ui u, int x, int page, int count, IntConsumer change) {
        if (count < 2) return;
        u.button("<", x, 159, 16, 16, false, page > 0, () -> change.accept(page - 1));
        u.center((page + 1) + "/" + count, x + 32, 163, 28, MID);
        u.button(">", x + 48, 159, 16, 16, false, page + 1 < count, () -> change.accept(page + 1));
    }

    private int list(Ui u, List<Job> rows, Consumer<String> send) {
        int mini = -1;
        glyph(u, 21, 166, LIST, GOLD);
        u.text("Мои заявки", 31, 163, 64, CREAM);
        pages(u, 100, page, (count() + 2) / 3, n -> {
            if (demo) {
                page = n;
                select(samples.get(n * 3));
            } else send.accept("@engineering-page:" + n);
        });
        for (int i = 0; i < rows.size(); i++) {
            Job j = rows.get(i);
            int y = 182 + i * 47;
            boolean current = j == selected;
            boolean stop = j.state == State.LIVE;
            boolean waiting = stop && j.stopRequested != 0 && System.nanoTime() - j.stopRequested < 8_000_000_000L;
            boolean hot = u.over(13, y, 152, 42);
            u.hit(13, y, 152, 42, () -> select(j));
            u.box(13, y, 152, 42, current ? 0xff1a363d : hot ? 0xff1e2d3b : 0xff101d2a,
                    current ? 0xff60b6ac : hot ? GOLD : 0xff374956);
            if (current) {
                u.fill(13, y + 6, 1, 30, MINT);
                diamond(u, 13, y + 21, 2, MINT);
            }
            j.icon(u, 18, y + 8, 26);
            int end = stop ? 137 : 157;
            String phase = waiting ? "Запрошено" : stop && j.step >= 0 ? STAGES[j.step] : j.status();
            u.text(j.name, 49, y + 6, end - 49, current ? CREAM : WHITE);
            if (stop && u.over(141, y + 12, 18, 18)) {
                u.text(waiting ? "Ожидаем ответ" : "Остановить?", 49, y + 18, end - 49, waiting ? MID : RED);
            } else {
                u.text(phase, 49, y + 18, end - 75, j.state.color);
            u.center(j.step < 0 ? "—" : j.percent + "%", end - 11, y + 18, 22, MID);
            }
            for (int n = 0; n < STAGES.length; n++) {
                int x = 49 + n * (end - 49) / STAGES.length;
                int width = (end - 49) / STAGES.length - 1;
                State state = j.at(n);
                if (state.failed()) {
                    glyph(u, x + width / 2, y + 33, MINI_X, RED);
                    if (u.over(x - 1, y + 27, width + 2, 13)) mini = i;
                } else u.fill(x, y + 32, width, 2, state == State.LATER ? 0xff374958 : state.color);
            }
            if (j.state.failed() && j.step < 0) {
                glyph(u, 23, y + 32, MINI_X, RED);
                if (hot) mini = i;
            }
            if (stop) {
                boolean over = u.over(141, y + 12, 18, 18);
                u.box(141, y + 12, 18, 18, over ? 0xff3d2933 : INK, waiting ? DIM : over ? RED : 0xff75664f);
                u.box(147, y + 18, 6, 6, 0, waiting ? DIM : over ? RED : GOLD);
                u.hit(141, y + 12, 18, 18, () -> { if (!waiting) confirming = j; });
            }
        }
        return mini;
    }

    private int track(Ui u, Job j) {
        int hovered = -1;
        for (int i = 0; i < 8; i++) {
            int x = 40 + i * 54;
            boolean reached = i < j.step || j.state == State.DONE;
            u.box(x, 109, 55, 5, INK, RULE);
            u.fill(x, 111, 54, 2, reached ? 0xff55b9ac : 0xff314354);
            diamond(u, x + 27, 112, 2, reached ? 0xffacefd6 : 0xff536174);
        }
        for (int i = 0; i < STAGES.length; i++) {
            int x = 40 + 54 * i;
            final int step = i;
            boolean hot = u.over(x - 26, 95, 53, 51);
            u.hit(x - 26, 95, 53, 51, () -> pick(step));
            if (hot) hovered = i;
            State state = j.at(i);
            int r = switch (state) { case LATER -> 8; case STOPPED, FAILED, REJECTED -> 14; case DONE -> 11; default -> 12; };
            int bg = switch (state) {
                case LATER -> 0xff162534;
                case STOPPED, FAILED, REJECTED -> 0xff551f2c;
                case DONE -> 0xff104141;
                default -> 0xff473523;
            };
            if (hot || i == filter) diamond(u, x, 112, r + 3, hot ? CREAM : GOLD);
            diamond(u, x, 112, r + 2, INK);
            diamond(u, x, 112, r, state.color);
            diamond(u, x, 112, r - 1, bg);
            if (state == State.LATER) diamond(u, x, 112, 2, 0xff5a6e80);
            else {
                String[] mask = switch (state) {
                    case DONE -> CHECK;
                    case STOPPED, FAILED, REJECTED -> CROSS;
                    case PARTIAL -> PAUSE;
                    case STOPPING -> PAUSE;
                    default -> CLOCK;
                };
                glyph(u, x, 112, mask, state.color);
            }
            u.center(STAGES[i], x, 131, 51, hot || i == filter ? CREAM : state.color);
            if (i == filter) {
                u.fill(x - 14, 144, 28, 1, GOLD);
                diamond(u, x, 144, 2, GOLD);
            }
        }
        return hovered;
    }

    private void log(Ui u, Job j) {
        glyph(u, 191, 166, BOOK, GOLD);
        u.text("Журнал событий", 201, 163, 88, CREAM);
        List<Entry> events = j.events.reversed();
        if (filter != -1) {
            events = events.stream().filter(e -> e.step == filter).toList();
            diamond(u, 295, 167, 2, GOLD);
            u.text(STAGES[filter], 304, 163, 50, GOLD);
            u.button("Все этапы", 361, 159, 66, 16, false, true, () -> pick(-1));
        }
        int count = Math.max(1, (events.size() + 5) / 6);
        logPage = Math.min(logPage, count - 1);
        pages(u, 433, logPage, count, n -> logPage = n);
        u.fill(186, 180, 312, 1, RULE);
        if (events.isEmpty()) {
            String title = !demo && j.state.failed() && (filter == -1 || filter == j.step) ? j.failureText() :
                    !demo ? "Нет записей на этом этапе" : j.state == State.STOPPED ?
                    "Заявка остановилась раньше" : "Этап ещё не начался";
            u.center(title, 341, 230, 294, CREAM);
            if (filter >= 0) u.center(HELP[filter], 341, 248, 294, MID);
        }
        int offset = logPage * 6;
        int n = Math.min(6, events.size() - offset);
        for (int i = 0; i < n; i++) {
            Entry e = events.get(offset + i);
            int y = 193 + 19 * i;
            boolean error = e.state.failed(), fresh = e == j.events.getLast();
            int marker = error ? RED : e.state == State.STOPPING ? AMBER : fresh ? j.state.color : MINT;
            if (fresh) u.fill(183, y - 9, 318, 18, error ? 0xff3b222f : j.state == State.DONE ? 0xff142f35 : 0xff2a2a27);
            if (i < n - 1) u.fill(237, y + 3, 1, 14, 0xff3f5460);
            if (error) glyph(u, 237, y, MINI_X, RED);
            else {
                diamond(u, 237, y, fresh || e.state == State.STOPPING ? 4 : 2, marker);
                if (fresh || e.state == State.STOPPING) diamond(u, 237, y, 2, INK);
            }
            u.text(e.at, 186, y - 4, 44, fresh ? WHITE : MID);
            u.text(e.step < 0 ? "—" : STAGES[e.step], 246, y - 4, 54, fresh ? marker : MID);
            u.text(e.message, 306, y - 4, 191, error ? 0xffffaca3 : fresh ? CREAM : WHITE);
        }
        u.fill(186, 300, 312, 1, RULE);
        String hint = j.serverHistory ? j.state.failed() ? j.failureText() :
                j.state == State.PARTIAL && !j.reason.isBlank() ? j.reason : "События сервера по местному времени." :
                !demo ? "Время получения событий на этом клиенте." : switch (j.state) {
            case STOPPED -> "Рабочая версия предмета сохранена.";
            case DONE -> "Механика загружена в демо.";
            case STOPPING -> "Ждём подтверждения остановки.";
            default -> "Процент зависит от пройденных этапов.";
        };
        boolean failed = j.serverHistory && j.state.failed();
        glyph(u, 192, 314, failed ? MINI_X : j.state == State.STOPPED ? SHIELD : CLOCK,
                failed ? RED : j.state == State.LIVE ? GOLD : MINT);
        u.text(hint, 203, 310, 294, failed ? 0xffffaca3 : j.state == State.LIVE ? MID : MINT);
    }

    private static void failureTip(Ui u, Job j, int index) {
        // Keep the entire reason visible, even for long localized rejection messages.
        int x = index < 5 ? 7 : 185;
        int w = 320;
        int y = 41;
        if (index >= 0) {
            diamond(u, 40 + index * 54, 92, 5, RED);
            diamond(u, 40 + index * 54, 92, 4, INK);
        }
        u.box(x, y, w, 94 - y, INK, RED);
        u.fill(x + 2, y + 2, w - 4, 14, 0xff30202d);
        u.text(index < 0 ? "Этап неизвестен" : HEADINGS[index], x + 8, y + 5, w - 94, CREAM);
        u.center(j.status(), x + w - 42, y + 5, 68, RED);
        String reason = j.failureText();
        for (int i = 0; i < 3 && !reason.isBlank(); i++) {
            String line = i == 2 ? reason : u.font.plainSubstrByWidth(reason, w - 16);
            if (line.length() < reason.length() && line.lastIndexOf(' ') > 0) {
                line = line.substring(0, line.lastIndexOf(' '));
            }
            u.text(line, x + 8, y + 20 + i * 10, w - 16, 0xffffaca3);
            reason = reason.substring(line.length()).stripLeading();
        }
    }

    private void tooltip(Ui u, Job j, int index) {
        State state = j.at(index);
        boolean failed = state.failed();
        if (failed && j.serverHistory) {
            failureTip(u, j, index);
            return;
        }
        List<Entry> events = j.events.reversed().stream().filter(e -> e.step == index).limit(failed ? 1 : 3).toList().reversed();
        int x = index < 5 ? 7 : 273, w = index < 5 ? 264 : 232;
        int y = events.size() == 3 ? 41 : 46;
        int cx = 40 + index * 54;
        diamond(u, cx, 92, 5, state.color);
        diamond(u, cx, 92, 4, INK);
        u.box(x, y, w, 94 - y, INK, state.color);
        u.fill(x + 2, y + 2, w - 4, 14, failed ? 0xff30202d : 0xff1c2a39);
        u.text(HEADINGS[index], x + 8, y + 5, w - 94, CREAM);
        String label = demo || j.serverHistory && state != State.LATER ? state.label :
                events.isEmpty() ? "Нет записей" : j.serverHistory ? "События" : "Наблюдения";
        u.center(label, x + w - 42, y + 5, 68, state.color);
        if (events.isEmpty()) u.text(HELP[index], x + 8, y + 26, w - 16, MID);
        for (int n = 0; n < events.size(); n++) {
            Entry e = events.get(n);
            int lineY = y + (events.size() == 1 && !failed ? 26 : 20) + n * 11;
            u.text(e.at, x + 8, lineY, 43, MID);
            u.text(e.message, x + 56, lineY, w - 63, failed ? 0xffffaca3 : WHITE);
        }
        if (failed) u.text("Рабочая версия сохранена.", x + 8, y + 32, w - 16, MID);
    }

    private void confirm(Ui u, Job j, Consumer<String> send) {
        u.block();
        u.fill(4, 4, 504, 326, 0xbb030a15);
        u.box(107, 100, 298, 134, 0xff101c29, GOLD);
        u.box(110, 103, 292, 128, 0, 0xff604f3a);
        u.title("Остановить заявку?", 123, 116, 244, CREAM);
        u.fill(122, 141, 268, 1, 0xff746347);
        u.text("Будет отменена заявка на «" + j.name + "».", 123, 151, 265, WHITE);
        u.text("Рабочая версия предмета сохранится.", 123, 166, 265, MID);
        u.button("Отмена", 123, 193, 114, 24, false, true, () -> confirming = null);
        u.button("Остановить", 244, 193, 145, 24, true, true, () -> stop(j, send));
    }

    private static void diamond(Ui u, int x, int y, int radius, int color) {
        int size = Math.round(radius * 1.41421356f);
        var pose = u.g.pose();
        pose.pushPose();
        pose.translate(x, y, 0);
        pose.mulPose(Axis.ZP.rotationDegrees(45));
        pose.translate(-size * .5f, -size * .5f, 0);
        u.fill(0, 0, size, size, color);
        pose.popPose();
    }

    private static final String[] CROSS = {"##.....##","###...###",".###.###.","..#####..","...###...","..#####..",".###.###.","###...###","##.....##"};
    private static final String[] MINI_X = {"#...#",".#.#.","..#..",".#.#.","#...#"};
    private static final String[] CHECK = {"........#",".......##","......##.","#....##..","##..##...",".####....","..##....."};
    private static final String[] CLOCK = {"#######",".#####.","..###..","...#...","..#.#..",".#...#.",".#####.","#######"};
    private static final String[] PAUSE = {"##.##","##.##","##.##","##.##","##.##","##.##","##.##"};
    private static final String[] LIST = {"....#....","..##.##..","##.....##","..##.##..","##..#..##","..##.##..","##..#..##","..##.##..","....#...."};
    private static final String[] BOOK = {"####.####","#...#...#","#.#.#.#.#","#...#...#","#.#.#.#.#","#...#...#","####.####","....#...."};
    private static final String[] SHIELD = {"...###...", "###...###", "#...#...#", "#...#...#", ".#..#..#.", ".#..#..#.", "..#...#..", "...#.#...", "....#...."};

    private static void glyph(Ui u, int x, int y, String[] shape, int color) {
        for (int i = 0; i < shape.length; i++) {
            String line = shape[i];
            for (int start = line.indexOf('#'); start >= 0; start = line.indexOf('#', start)) {
                int end = line.indexOf('.', start);
                if (end < 0) end = line.length();
                u.fill(x + start - line.length() / 2, y + i - shape.length / 2, end - start, 1, color);
                start = end;
            }
        }
    }
}
