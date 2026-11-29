package dev.rut9.ticket;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import dev.rut9.config.Rut9Config;

import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/**
 * Категории и готовые ответы для колеса. Файл config/rut9/quick_replies.json создаётся при первом запуске —
 * правьте его как угодно (от 2 до 8 категорий), затем /t9 reload или перезайдите в мир.
 */
public final class QuickReplies {
    public static final class Category {
        public String name = "";
        public String icon = "•";
        public List<String> replies = new ArrayList<>();

        public Category() {}

        Category(String name, String icon, String... replies) {
            this.name = name;
            this.icon = icon;
            this.replies = new ArrayList<>(List.of(replies));
        }
    }

    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create();

    private QuickReplies() {}

    private static Path file() { return Rut9Config.dir().resolve("quick_replies.json"); }

    private static List<Category> defaults() {
        List<Category> l = new ArrayList<>();
        l.add(new Category("Приветствие", "☺",
                "Здравствуйте! Слушаю вас, опишите, пожалуйста, вашу ситуацию.",
                "Добрый день! Чем могу помочь?",
                "Приветствую! Модератор на связи, пишите.",
                "Здравствуйте! Ваше обращение принято в работу."));
        l.add(new Category("Помощь", "?",
                "Опишите ситуацию подробнее: что произошло и когда.",
                "Уточните, пожалуйста, ваш игровой ник и время, когда это случилось.",
                "Приложите скриншот или видео (ссылкой), так будет проще разобраться.",
                "Сейчас разберусь, ожидайте, пожалуйста.",
                "Попробуйте ещё раз и напишите, что получилось."));
        l.add(new Category("Тех. поддержка", "⚙",
                "Попробуйте перезайти на сервер и проверьте, осталась ли проблема.",
                "Проверьте версию клиента и наличие обновлений модов.",
                "Перезапустите игру и очистите кеш лаунчера.",
                "Передал информацию технической администрации, ожидайте ответа."));
        l.add(new Category("Правила", "≡",
                "Пожалуйста, ознакомьтесь с правилами сервера.",
                "Это действие нарушает правила сервера.",
                "Такое поведение запрещено правилами, прошу его прекратить.",
                "Подробности есть в правилах сервера, прочтите соответствующий пункт."));
        l.add(new Category("Жалоба", "⚠",
                "Для жалобы укажите ник нарушителя, время и что именно произошло.",
                "Нужны доказательства: скриншот или видео.",
                "Жалоба принята и будет рассмотрена в ближайшее время.",
                "Жалоба рассмотрена, меры приняты. Спасибо за обращение!"));
        l.add(new Category("Другое", "…",
                "Ожидайте, пожалуйста, я уточняю информацию.",
                "Ваш вопрос решён? Если да, тикет можно закрыть.",
                "Нужна дополнительная информация, напишите подробнее.",
                "Тикет будет закрыт. Хорошей игры!"));
        return l;
    }

    public static List<Category> load() {
        Path p = file();
        try {
            if (Files.exists(p)) {
                try (Reader r = Files.newBufferedReader(p, StandardCharsets.UTF_8)) {
                    Category[] arr = GSON.fromJson(r, Category[].class);
                    List<Category> out = new ArrayList<>();
                    if (arr != null) {
                        for (Category c : arr) {
                            if (c == null || c.name == null || c.name.isBlank()) continue;
                            if (c.replies == null) continue;
                            c.replies.removeIf(s -> s == null || s.isBlank());
                            if (c.replies.isEmpty()) continue;
                            if (c.icon == null || c.icon.isBlank()) c.icon = "•";
                            out.add(c);
                            if (out.size() >= 8) break;
                        }
                    }
                    if (out.size() >= 2) return out;
                }
            }
        } catch (Exception ignored) {
        }
        List<Category> d = defaults();
        try {
            Files.createDirectories(Rut9Config.dir());
            if (!Files.exists(p)) Files.writeString(p, GSON.toJson(d), StandardCharsets.UTF_8);
        } catch (Exception ignored) {
        }
        return d;
    }
}
