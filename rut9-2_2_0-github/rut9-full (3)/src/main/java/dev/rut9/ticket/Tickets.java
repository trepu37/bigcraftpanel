package dev.rut9.ticket;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Номер тикета, с которым работает модератор. Берётся из ваших команд («/ticket view 9074», «/ticket add 9074 …»)
 * и из выбора в колесе быстрых ответов.
 */
public final class Tickets {
    private static final Pattern P =
            Pattern.compile("ticket\\s+(?:view|add|reply|close|take|info)\\s+#?(\\d{1,9})", Pattern.CASE_INSENSITIVE);
    private static volatile int current;

    private Tickets() {}

    public static int current() { return current; }

    public static void set(int id) { current = Math.max(0, id); }

    private static int find(String s) {
        if (s == null) return 0;
        Matcher m = P.matcher(s);
        int last = 0;
        while (m.find()) {
            try { last = Integer.parseInt(m.group(1)); } catch (NumberFormatException ignored) { }
        }
        return last;
    }

    /** Ваша собственная команда: всегда обновляет номер. */
    public static void scanOwn(String command) {
        int id = find(command);
        if (id > 0) current = id;
    }

    /**
     * Строка из чата. Номер тикета из входящих сообщений больше НЕ подхватывается: выбор тикета — только ваш
     * (клик по тикету в списке, ввод номера в поле поиска, свои команды «/ticket view N», «/t9 ticket N»).
     * Раньше первый прилетевший тикет выбирался сам и перехватывал ответ.
     */
    public static void scanIncoming(String line) {
        // намеренно пусто
    }
}
