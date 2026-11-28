package dev.rut9.ticket;

import dev.rut9.config.Rut9Config;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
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
    }

    public static synchronized void startView(int id) {
        for (Entry e : MAP.values()) if (e.id == id) e.details.clear();
        viewId = id;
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
        if (low.matches("ticket\\s+list.*")) {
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

    public static synchronized void onLine(String raw) {
        if (raw == null) return;
        String line = COLOR.matcher(raw).replaceAll("").replaceAll("\\s+", " ").strip();
        if (line.isEmpty()) return;
        long now = System.currentTimeMillis();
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
            if (id == null) {
                m = BARE.matcher(line);
                if (m.find()) id = parse(m.group(1));
            }
        }

        if (inView && (id == null || id == viewId)) {
            Entry e = MAP.get(viewId);
            if (e == null) {
                e = new Entry(viewId);
                MAP.put(viewId, e);
            }
            if (e.details.size() < MAX_DETAILS && !line.equals(e.line)) e.details.add(line);
            e.seen = now;
            if (id != null && e.line.isEmpty()) e.line = line;
            return;
        }
        if (id == null) return;

        Entry e = MAP.get(id);
        if (e == null) {
            e = new Entry(id);
            MAP.put(id, e);
        }
        e.line = line;
        e.seen = now;
        if (inList) listFound++;
        while (MAP.size() > MAX_ENTRIES) {
            Integer first = MAP.keySet().iterator().next();
            MAP.remove(first);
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
