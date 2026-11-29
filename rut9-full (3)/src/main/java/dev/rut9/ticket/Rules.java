package dev.rut9.ticket;

import dev.rut9.config.Rut9Config;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Правила сервера и быстрый поиск пункта по ключевым словам («нонрп», «2 барахолки», «флуд», «4.5»).
 * Источник: assets/rut9/rp/rules.txt внутри мода. Если положить свой файл config/rut9/rules.txt —
 * будет использоваться он (формат тот же: «1.2 Текст… [Наказание: …]»). Перечитывается при открытии колеса.
 */
public final class Rules {
    public static final class Article {
        public final String id;      // «4.5»
        public final String section; // «ПРАВИЛА RP ПРОЦЕССА»
        public final String text;    // весь текст пункта, одной строкой
        public final String title;   // первая фраза («Запрещены NRP, FunRP и NRD.»)
        public final String penalty; // «Деморган от 20 до 100 минут» (может быть пустым)
        final Set<String> words = new LinkedHashSet<>();
        final Set<String> headWords = new LinkedHashSet<>();
        final String head;           // начало текста (для веса совпадений)

        Article(String id, String section, String text, String title, String penalty) {
            this.id = id;
            this.section = section;
            this.text = text;
            this.title = title;
            this.penalty = penalty;
            this.head = norm(title);
            for (String w : tokens(this.head)) headWords.add(w);
            for (String w : tokens(norm(text + " " + section))) words.add(w);
        }
    }

    public record Hit(Article article, int score) {}

    private static final Pattern ART = Pattern.compile("^(\\d{1,2}\\.\\d{1,2}(?:\\.\\d{1,2})?)\\s+(.*)$");
    private static final Pattern HEAD = Pattern.compile("^(\\d{1,2})\\.\\s*\\|\\s*(.+)$");
    private static final Pattern PEN = Pattern.compile("\\[\\s*Наказание\\s*:\\s*([^\\]]*)\\]", Pattern.CASE_INSENSITIVE);

    private static volatile List<Article> articles = List.of();
    private static volatile boolean loaded;

    private Rules() {}

    public static synchronized void load() {
        List<String> lines = new ArrayList<>();
        try {
            Path p = Rut9Config.dir().resolve("rules.txt");
            if (Files.exists(p)) lines = Files.readAllLines(p, StandardCharsets.UTF_8);
        } catch (Exception ignored) {
        }
        if (lines.isEmpty()) {
            try (InputStream in = Rules.class.getResourceAsStream("/assets/rut9/rp/rules.txt")) {
                if (in != null) {
                    BufferedReader br = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8));
                    String l;
                    while ((l = br.readLine()) != null) lines.add(l);
                }
            } catch (Exception ignored) {
            }
        }
        articles = parse(lines);
        loaded = true;
    }

    public static List<Article> all() {
        if (!loaded) load();
        return articles;
    }

    private static List<Article> parse(List<String> lines) {
        List<Article> out = new ArrayList<>();
        String section = "";
        String id = null;
        StringBuilder sb = new StringBuilder();
        for (String raw : lines) {
            String l = raw.strip();
            if (l.isEmpty() || l.startsWith("──")) continue;
            Matcher h = HEAD.matcher(l);
            if (h.matches()) {
                flush(out, id, section, sb);
                id = null;
                sb.setLength(0);
                section = h.group(2).strip();
                continue;
            }
            Matcher a = ART.matcher(l);
            if (a.matches()) {
                flush(out, id, section, sb);
                id = a.group(1);
                sb.setLength(0);
                sb.append(a.group(2));
                continue;
            }
            if (id != null) sb.append('\n').append(l);
        }
        flush(out, id, section, sb);
        return out;
    }

    private static void flush(List<Article> out, String id, String section, StringBuilder sb) {
        if (id == null || sb.length() == 0) return;
        String body = sb.toString();
        StringBuilder pen = new StringBuilder();
        Matcher m = PEN.matcher(body);
        while (m.find()) {
            if (pen.length() > 0) pen.append("; ");
            pen.append(m.group(1).strip());
        }
        String clean = PEN.matcher(body).replaceAll("").replace('\n', ' ').replaceAll("\\s+", " ").strip();
        String first = body.split("\n", 2)[0];
        first = PEN.matcher(first).replaceAll("").strip();
        int dot = firstSentenceEnd(first);
        String title = dot > 0 ? first.substring(0, dot + 1) : first;
        out.add(new Article(id, section, clean, title.strip(), pen.toString()));
    }

    private static int firstSentenceEnd(String s) {
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if ((c == '.' || c == ';') && (i + 1 >= s.length() || s.charAt(i + 1) == ' ')) return i;
            if (c == ':') return i;
        }
        return -1;
    }

    // ------------------------------------------------------------------ поиск

    private static final Map<String, String> ALIAS = new HashMap<>();
    private static final Set<String> STRONG = Set.of("nrp", "dm", "sk", "mg", "pg", "rk", "nrd", "funrp", "leaverp", "lr", "ck", "pk", "fck");

    static {
        put("нрп nonrp non-rp non_rp нонрп нон-рп non-рп nonрп nrp", "nrp");
        put("фанрп funrp фан-рп", "funrp");
        put("дм dm дэм дезматч", "dm deathmatch");
        put("ск sk спавнкил спаун", "sk spawnkill");
        put("мг mg метагейминг метагейм", "mg metagaming");
        put("пг pg пауэргейминг", "pg powergaming");
        put("рк rk", "rk repeatkill");
        put("лр lr ливрп уход", "leaverp ухода");
        put("нрд nrd", "nrd вождение");
        put("цк ck пк pk", "ck pk убийство");
        put("мультиак мультиаккаунт мульт твинк твинки", "аккаунтов твинк");
        put("капс caps", "верхним");
        put("мат маты оск оскорбление оскорбления", "оскорбительн");
        put("слив", "личной информации");
        put("кликер макрос читы чит", "кликеров макросов модификаций");
        put("багоюз багоюзер баг баги", "багов баганых");
        put("ник никнейм", "никнейм");
        put("рпник рп-ник", "RP-никнейм");
        put("админ администратор", "администрации");
        put("барахолка барахолки барахолок", "барахолка бизнесов");
        put("музыка музыку", "музыки музыку");
        put("грабеж ограбление", "ограбление");
        put("наручники", "наручников");
        put("форма", "формы");
        put("гетто", "гетто");
        put("постройка стройка дом", "строительство");
    }

    private static void put(String keys, String extra) {
        for (String k : keys.split(" ")) ALIAS.put(norm(k), extra);
    }

    static String norm(String s) {
        return s.toLowerCase(Locale.ROOT).replace('ё', 'е');
    }

    private static List<String> tokens(String s) {
        List<String> r = new ArrayList<>();
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (Character.isLetterOrDigit(c) || c == '-' || c == '_') b.append(c);
            else if (b.length() > 0) { r.add(b.toString()); b.setLength(0); }
        }
        if (b.length() > 0) r.add(b.toString());
        return r;
    }

    private static boolean prefixMatch(Article a, String t) {
        if (t.length() < 2) return false;
        int pl = t.length() <= 3 ? t.length() : Math.max(3, t.length() - 2);
        String p = t.substring(0, pl);
        for (String w : a.words) if (w.startsWith(p)) return true;
        return false;
    }

    /** До {@code max} наиболее подходящих пунктов. Пустой запрос — пустой список. */
    public static List<Hit> search(String query, int max) {
        List<Hit> out = new ArrayList<>();
        if (query == null) return out;
        String q = norm(query).strip();
        if (q.isEmpty()) return out;

        // 1) номер пункта: «4.5», «п 4.5», «4» (весь раздел)
        Matcher num = Pattern.compile("(?<![\\d.])(\\d{1,2}(?:\\.\\d{1,2}){1,2})(?![\\d])").matcher(q);
        boolean hasNum = false;
        List<Hit> byNum = new ArrayList<>();
        while (num.find()) {
            hasNum = true;
            for (Article a : all()) if (a.id.equals(num.group(1))) byNum.add(new Hit(a, 1000));
        }
        if (!byNum.isEmpty()) {
            for (Hit h : byNum) { out.add(h); if (out.size() >= max) return out; }
        }

        // 2) слова + псевдонимы
        Set<String> terms = new LinkedHashSet<>();
        for (String t : tokens(q)) {
            if (t.matches("\\d+(\\.\\d+)*")) continue;
            String ex = ALIAS.get(t);
            if (ex == null || t.length() > 3) terms.add(t);
            if (ex != null) for (String e : tokens(norm(ex))) terms.add(e);
        }
        if (terms.isEmpty()) return out;

        List<Hit> scored = new ArrayList<>();
        for (Article a : all()) {
            int score = 0;
            for (String t : terms) {
                if (STRONG.contains(t)) { // аббревиатуры ищем только точным словом; в заголовке пункта — сильнее
                    if (a.headWords.contains(t)) score += 12;
                    else if (a.words.contains(t)) score += 2;
                    continue;
                }
                if (!prefixMatch(a, t)) continue;
                score += 3;
                int pl = t.length() <= 3 ? t.length() : Math.max(3, t.length() - 2);
                if (a.head.contains(t.substring(0, pl))) score += 4;
            }
            score -= a.text.length() / 400; // длинные «справочные» пункты (4.1, 1.16) не должны вытеснять точные
            if (score > 0) scored.add(new Hit(a, score));
        }
        scored.sort((x, y) -> y.score != x.score ? Integer.compare(y.score, x.score) : compareId(x.article.id, y.article.id));
        int best = scored.isEmpty() ? 0 : scored.get(0).score;
        for (Hit h : scored) {
            if (best >= 8 && h.score * 5 < best * 2) break; // слабее 40% от лучшего — шум
            boolean dup = false;
            for (Hit o : out) if (o.article == h.article) { dup = true; break; }
            if (!dup) out.add(h);
            if (out.size() >= max) break;
        }
        return out;
    }

    private static int compareId(String a, String b) {
        String[] x = a.split("\\."), y = b.split("\\.");
        for (int i = 0; i < Math.max(x.length, y.length); i++) {
            int xi = i < x.length ? Integer.parseInt(x[i]) : -1;
            int yi = i < y.length ? Integer.parseInt(y[i]) : -1;
            if (xi != yi) return Integer.compare(xi, yi);
        }
        return 0;
    }

    /** Готовый ответ игроку по пункту. Не длиннее {@code maxLen} символов. */
    public static String reply(Article a, int maxLen) {
        String title = a.title;
        if (title.endsWith(":") || title.endsWith(";")) title = title.substring(0, title.length() - 1) + ".";
        String s = "Согласно п. " + a.id + " правил: " + title;
        if (!a.penalty.isEmpty()) s += " Наказание: " + a.penalty + ".";
        s = s.replaceAll("\\s+", " ").strip();
        if (s.length() > maxLen) s = s.substring(0, Math.max(0, maxLen - 1)).stripTrailing() + "…";
        return s;
    }
}
