package dev.rut9.config;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;

import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * Настройки картинки колеса: config/rut9/wheel.json. Файл создаётся при первом открытии колеса.
 * Все размеры и координаты — в ПИКСЕЛЯХ САМОЙ КАРТИНКИ (текстуры). Правьте файл и просто заново откройте колесо —
 * перекомпилировать и перезапускать игру не нужно.
 *
 * Как подгонять: откройте колесо и посмотрите, совпадает ли подсветка с секторами на картинке.
 *  - подсветка смещена вбок/вверх         → centerX / centerY
 *  - подсветка начинается не там (центр)  → innerRadius;  заканчивается не там (край) → outerRadius
 *  - подсветка повёрнута                  → startAngle (угол центра первого сектора; -90 = сверху, по часовой)
 *  - подсветка «толще/тоньше» щелей       → gap (ширина щели между секторами), inset (отступ от краёв кольца)
 */
public final class WheelConfig {
    /** Идентификатор текстуры. Если её нет, колесо рисуется кодом (запасной вариант). */
    public String texture = "rut9:textures/gui/wheel.png";
    /** Размер картинки в пикселях. */
    public int textureWidth = 512;
    public int textureHeight = 512;
    /** Центр колеса на картинке, пиксели. */
    public double centerX = 256;
    public double centerY = 256;
    /** Внутренний радиус кольца секторов (граница с центральным кругом) и внешний, пиксели картинки. */
    public double innerRadius = 102;
    public double outerRadius = 224;
    /** Угол центра первого сектора, градусы. 0 — вправо, положительные — по часовой. -90 — строго вверх. */
    public double startAngle = -90;
    /** Ширина щели между секторами и радиальный отступ подсветки, пиксели картинки. */
    public double gap = 24;
    public double inset = 10;
    /** Расстояние от центра до подписи категории (пиксели картинки). 0 — посередине кольца. */
    public double labelRadius = 0;
    /** Цвет подсветки #RRGGBB и её прозрачность (0–255) при наведении / у открытого сектора. */
    public String highlightColor = "#9B5CFF";
    public int hoverAlpha = 96;
    public int openAlpha = 150;
    /** Множитель размера колеса на экране (1 = авто). */
    public double scale = 1.0;

    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create();

    public static Path file() { return Rut9Config.dir().resolve("wheel.json"); }

    public static WheelConfig load() {
        Path p = file();
        WheelConfig c = null;
        try {
            if (Files.exists(p)) {
                try (Reader r = Files.newBufferedReader(p, StandardCharsets.UTF_8)) {
                    c = GSON.fromJson(r, WheelConfig.class);
                }
            }
        } catch (Exception ignored) {
        }
        boolean fresh = c == null;
        if (fresh) c = new WheelConfig();
        c.sanitize();
        if (fresh) {
            try {
                Files.createDirectories(Rut9Config.dir());
                if (!Files.exists(p)) Files.writeString(p, GSON.toJson(c), StandardCharsets.UTF_8);
            } catch (Exception ignored) {
            }
        }
        return c;
    }

    private void sanitize() {
        if (texture == null || texture.isBlank()) texture = "rut9:textures/gui/wheel.png";
        if (textureWidth < 16) textureWidth = 16;
        if (textureHeight < 16) textureHeight = 16;
        if (outerRadius < 10) outerRadius = 10;
        if (innerRadius < 0) innerRadius = 0;
        if (innerRadius > outerRadius - 4) innerRadius = outerRadius - 4;
        if (gap < 0) gap = 0;
        if (inset < 0) inset = 0;
        if (scale < 0.3) scale = 0.3;
        if (scale > 3) scale = 3;
        hoverAlpha = Math.max(0, Math.min(255, hoverAlpha));
        openAlpha = Math.max(0, Math.min(255, openAlpha));
        if (highlightColor == null) highlightColor = "#9B5CFF";
    }

    /** Цвет подсветки без прозрачности (0xRRGGBB). */
    public int rgb() {
        try {
            String s = highlightColor.trim();
            if (s.startsWith("#")) s = s.substring(1);
            return Integer.parseInt(s, 16) & 0xFFFFFF;
        } catch (Exception e) {
            return 0x9B5CFF;
        }
    }
}
