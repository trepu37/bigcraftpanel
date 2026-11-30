package dev.rut9.ticket;

import dev.rut9.config.Rut9Config;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.network.ClientPlayNetworkHandler;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Список активных тикетов, собранный из чата. Источники:
 *  - ответ сервера на «/ticket list» (разбирается эвристически: строка с номером — это тикет);
 *  - сообщение о новом тикете («… /ticket view 9074», «Новый тикет #9074 …»);
 *  - ответ на «/ticket view N» — показывается как текст обращения игрока.
 * Формат сервера мод заранее не знает, поэтому всё, что пришло в окнах после /ticket list и /ticket view,
 * дописывается в config/rut9/ticket_debug.log — по этому файлу формат можно уточнить.
 */
public final class TicketBoard {
    public static final class Entry {
        public final int id;
        public String line = "";
        /** Ник игрока («#9286 тикет от Angel_Demon15f»). */
        public String player = "";
        /** Команда из клика по строке в чате (если сервер её прислал) — пригодится для будущих кнопок. */
        public String click = "";
        public final List<String> details = new ArrayList<>();
        public long seen;

        Entry(int id) { this.id = id; }
    }

    private static final Pattern VIEW = Pattern.compile("ticket\\s+view\\s+#?(\\d{1,9})", Pattern.CASE_INSENSITIVE);
    private static final Pattern NEW = Pattern.compile(
            "(?:нов\\p{L}*\\s+(?:тикет|обращени|репорт)\\p{L}*|new\\s+ticket)[^\\d]{0,20}#?(\\d{3,9})",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
    private static final Pattern LABELLED = Pattern.compile(
            "(?:тикет\\p{L}*|ticket|id|№|#)\\s*[:#№]?\\s*(\\d{2,9})", Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
    private static final Pattern BARE = Pattern.compile("(?<![\\d:.])#?(\\d{3,9})(?![\\d:.])");
    private static final Pattern COLOR = Pattern.compile("§.");
    private static final Pattern STAMP = Pattern.compile("^\\[\\d{1,2}:\\d{2}(?::\\d{2})?\\]\\s*");
    private static final Pattern PLAYER = Pattern.compile("(?:тикет\\s+от|ticket\\s+from)\\s+\\W*?([A-Za-z0-9_]{3,16})\\W*$",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
    private static final Pattern PAGE = Pattern.compile("(?:страница|page)\\s+(\\d+)\\s*/\\s*(\\d+)",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
    private static int pagesRequested;
    private static boolean viewCapturing;
    private static final Pattern NEWT = Pattern.compile("нов\\p{L}*\\s+тикет\\s+от\\s+игрока\\s+\\W*?([A-Za-z0-9_]{3,16})",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);

    private static final long WINDOW_MS = 2500;
    private static final int MAX_ENTRIES = 60, MAX_DETAILS = 10;

    private static final Map<Integer, Entry> MAP = new LinkedHashMap<>();
    private static long listUntil, viewUntil, listStart;
    private static int viewId;
    private static int listFound;
    private static boolean pendingPrune;

    private TicketBoard() {}

    // ------------------------------------------------------------------ запросы

    public static synchronized void startList() {
        long now = System.currentTimeMillis();
        listStart = now;
        listUntil = now + WINDOW_MS;
        listFound = 0;
        pendingPrune = true;
        pagesRequested = 0;
    }

    private static synchronized void extendList() {
        listUntil = System.currentTimeMillis() + WINDOW_MS;
    }

    public static synchronized void startView(int id) {
        for (Entry e : MAP.values()) if (e.id == id) e.details.clear();
        viewId = id;
        viewCapturing = false;
        viewUntil = System.currentTimeMillis() + WINDOW_MS;
    }

    public static synchronized boolean loading() {
        return System.currentTimeMillis() < Math.max(listUntil, viewUntil);
    }

    /** Свои команды: вручную набранные «/ticket list», «/ticket view N», «/ticket close N» тоже обновляют список. */
    public static void onOwnCommand(String cmd) {
        if (cmd == null) return;
        String c = cmd.strip();
        if (c.startsWith("/")) c = c.substring(1);
        String low = c.toLowerCase();
        if (low.matches("ticket\\s+list\\s+([2-9]|\\d{2,}).*")) {
            extendList(); // следующая страница списка — продолжаем тот же сбор
        } else if (low.matches("ticket\\s+list.*")) {
            startList();
        } else {
            Matcher m = VIEW.matcher(c);
            if (m.find()) {
                try { startView(Integer.parseInt(m.group(1))); } catch (NumberFormatException ignored) { }
            } else {
                Matcher cl = Pattern.compile("ticket\\s+(?:close|done)\\s+#?(\\d{1,9})", Pattern.CASE_INSENSITIVE).matcher(c);
                if (cl.find()) {
                    try { remove(Integer.parseInt(cl.group(1))); } catch (NumberFormatException ignored) { }
                }
            }
        }
    }

    public static synchronized void remove(int id) { MAP.remove(id); }

    // ------------------------------------------------------------------ входящие строки

    /** Добавить тикет вручную (ввод номера в колесе), если его ещё нет в списке. */
    public static synchronized void ensure(int id) {
        if (id <= 0 || MAP.containsKey(id)) return;
        Entry e = new Entry(id);
        e.line = "(добавлен вручную)";
        e.seen = System.currentTimeMillis();
        MAP.put(id, e);
    }

    private static final Pattern MARK = Pattern.compile("(?:#|№)\\s*(\\d{3,9})");

    /** Одно сообщение чата: сервер мог прислать несколько строк сразу, поэтому режем по переводам строки. */
    public static synchronized void onLine(String raw) {
        if (raw == null) return;
        // «[Тикеты] » Новый тикет от игрока treepy69.» + строка «/ticket view 9292» — это новый тикет
        String all = STAMP.matcher(COLOR.matcher(raw).replaceAll("")).replaceFirst("");
        Matcher nt = NEWT.matcher(all.replace('\n', ' '));
        Matcher vm = VIEW.matcher(all);
        if (nt.find() && vm.find()) {
            Integer nid = parse(vm.group(1));
            if (nid != null) {
                Entry e = MAP.get(nid);
                if (e == null) {
                    e = new Entry(nid);
                    MAP.put(nid, e);
                }
                e.player = nt.group(1);
                e.line = "Новый тикет от игрока " + nt.group(1);
                e.seen = System.currentTimeMillis();
                while (MAP.size() > MAX_ENTRIES) MAP.remove(MAP.keySet().iterator().next());
                return;
            }
        }
        for (String part : raw.split("\\r?\\n")) onSingle(part);
    }

    private static void onSingle(String raw) {
        String line = COLOR.matcher(raw).replaceAll("").replaceAll("\\s+", " ").strip();
        line = STAMP.matcher(line).replaceFirst("").strip();
        if (line.isEmpty()) return;
        long now = System.currentTimeMillis();

        // «Страница 1/3»: если страниц больше — подтягиваем следующую
        if (now < listUntil) {
            Matcher pg = PAGE.matcher(line);
            if (pg.find()) {
                int cur = Integer.parseInt(pg.group(1)), all = Integer.parseInt(pg.group(2));
                if (cur < all && pagesRequested < 9) {
                    pagesRequested++;
                    extendList();
                    MinecraftClient mc = MinecraftClient.getInstance();
                    ClientPlayNetworkHandler h = mc != null ? mc.getNetworkHandler() : null;
                    if (h != null) h.sendChatCommand("ticket list " + (cur + 1));
                }
                return;
            }
        }

        // несколько тикетов в одной строке («#995 … #996 …») — каждый со своим куском текста
        if (now < listUntil) {
            Matcher mk = MARK.matcher(line);
            List<int[]> marks = new ArrayList<>();
            while (mk.find()) marks.add(new int[]{mk.start(), mk.end(), Integer.parseInt(mk.group(1))});
            if (marks.size() >= 2) {
                debug(line);
                for (int i = 0; i < marks.size(); i++) {
                    int end = i + 1 < marks.size() ? marks.get(i + 1)[0] : line.length();
                    int id = marks.get(i)[2];
                    Entry e = MAP.get(id);
                    if (e == null) {
                        e = new Entry(id);
                        MAP.put(id, e);
                    }
                    e.line = line.substring(marks.get(i)[0], end).strip();
                    Matcher pm2 = PLAYER.matcher(e.line);
                    if (pm2.find()) e.player = pm2.group(1);
                    e.seen = now;
                    listFound++;
                }
                return;
            }
        }
        boolean inList = now < listUntil, inView = now < viewUntil && viewId > 0;

        if (inList || inView) debug(line);

        Integer id = null;
        Matcher m = VIEW.matcher(line);
        if (m.find()) id = parse(m.group(1));
        if (id == null) {
            m = NEW.matcher(line);
            if (m.find()) id = parse(m.group(1));
        }
        if (id == null && inList) {
            m = LABELLED.matcher(line);
            if (m.find()) id = parse(m.group(1));
        }

        if (inView) {
            // ответ «/ticket view N»: нужен кусок между «Сообщения:» и кнопками «[Добавить сообщение] [Закрыть]»
            String low = line.toLowerCase();
            Entry ve = MAP.get(viewId);
            if (ve == null) {
                ve = new Entry(viewId);
                MAP.put(viewId, ve);
            }
            if (low.matches("сообщения\\s*:?")) {
                viewCapturing = true;
                ve.details.clear();
                ve.seen = now;
                return;
            }
            if (viewCapturing) {
                if (low.contains("добавить сообщение") || low.contains("[закрыть]")) {
                    viewCapturing = false;
                    return;
                }
                String t = line.replaceFirst("^[^\\p{L}\\p{N}]+", "").strip();
                if (!t.isEmpty() && ve.details.size() < MAX_DETAILS) ve.details.add(t);
                ve.seen = now;
                return;
            }
        }
        if (id == null) return;

        Entry e = MAP.get(id);
        if (e == null) {
            e = new Entry(id);
            MAP.put(id, e);
        }
        e.line = line;
        Matcher pm = PLAYER.matcher(line);
        if (pm.find()) e.player = pm.group(1);
        e.seen = now;
        if (inList) listFound++;
        while (MAP.size() > MAX_ENTRIES) {
            Integer first = MAP.keySet().iterator().next();
            MAP.remove(first);
        }
    }

    private static final Pattern RAW_RUN = Pattern.compile("RunCommand\\[command=(/?[^\\]\\n]+?)\\]");
    private static final Pattern RAW_CMD = Pattern.compile("command=(/?[^\\]\\n]+?)\\]");
    private static final Pattern RAW_LIT = Pattern.compile("literal\\{([^}]*)\\}");

    /**
     * Структура сообщения (message.toString()): по ней видно клик-команду и всплывающий текст строки тикета.
     * Пишется в ticket_debug.log; для каждой строки «#N …» запоминается команда, которую сервер вшил в клик —
     * ею мод открывает тикет при выборе в колесе. Найденный всплывающий текст показывается как сообщение.
     */
    public static synchronized void onRaw(String raw) {
        if (raw == null) return;
        long now = System.currentTimeMillis();
        if (!(now < listUntil || (now < viewUntil && viewId > 0))) return;
        if (!raw.contains("#") && !raw.contains("click") && !raw.contains("hover")) return;
        debug("RAW " + (raw.length() > 1500 ? raw.substring(0, 1500) + "…" : raw));
        try {
            Matcher idm = Pattern.compile("#(\\d{3,9})").matcher(raw);
            List<int[]> ids = new ArrayList<>();
            while (idm.find()) ids.add(new int[]{idm.start(), Integer.parseInt(idm.group(1))});
            for (int i = 0; i < ids.size(); i++) {
                int from = ids.get(i)[0];
                int to = i + 1 < ids.size() ? ids.get(i + 1)[0] : raw.length();
                String seg = raw.substring(from, to);
                Entry e = MAP.get(ids.get(i)[1]);
                if (e == null) continue;
                Matcher cm = RAW_RUN.matcher(seg);
                boolean found = cm.find();
                if (!found) {
                    cm = RAW_CMD.matcher(seg);
                    found = cm.find();
                }
                if (found) e.click = cm.group(1).strip();
                int h = seg.indexOf("ShowText");
                if (h >= 0) {
                    Matcher lm = RAW_LIT.matcher(seg.substring(h));
                    List<String> parts = new ArrayList<>();
                    while (lm.find()) {
                        String t = COLOR.matcher(lm.group(1)).replaceAll("").strip();
                        if (!t.isEmpty()) parts.add(t);
                    }
                    String hv = String.join(" ", parts);
                    String hl = hv.toLowerCase();
                    boolean hint = hl.contains("нажм") || hl.contains("клик") || hl.contains("click") || hl.contains("откр");
                    if (!parts.isEmpty() && !hint && e.details.isEmpty()) e.details.add(hv);
                }
            }
        } catch (Exception ignored) {
        }
    }

    private static Integer parse(String s) {
        try { return Integer.parseInt(s); } catch (NumberFormatException e) { return null; }
    }

    // ------------------------------------------------------------------ чтение

    /** Тикеты, новые сверху. */
    public static synchronized List<Entry> snapshot() {
        long now = System.currentTimeMillis();
        if (pendingPrune && now >= listUntil) {
            pendingPrune = false;
            if (listFound > 0) MAP.values().removeIf(e -> e.seen < listStart && e.id != Tickets.current());
        }
        List<Entry> l = new ArrayList<>(MAP.values());
        l.sort((a, b) -> Integer.compare(b.id, a.id));
        return l;
    }

    public static synchronized Entry get(int id) { return MAP.get(id); }

    // ------------------------------------------------------------------ отладочный журнал

    private static void debug(String line) {
        try {
            Path p = Rut9Config.dir().resolve("ticket_debug.log");
            if (Files.exists(p) && Files.size(p) > 60_000) return;
            Files.createDirectories(Rut9Config.dir());
            Files.writeString(p, line + System.lineSeparator(), StandardCharsets.UTF_8,
                    StandardOpenOption.CREATE, StandardOpenOption.APPEND);
        } catch (Exception ignored) {
        }
    }
}
