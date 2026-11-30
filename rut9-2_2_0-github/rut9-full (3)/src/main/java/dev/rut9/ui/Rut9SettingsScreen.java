package dev.rut9.ui;

import dev.rut9.Rut9Client;
import dev.rut9.config.Rut9Config;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.gui.widget.ButtonWidget;
import net.minecraft.text.Text;
import net.minecraft.util.Formatting;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import java.util.function.Supplier;

/**
 * Меню настроек мода. Открывается командой /t9 menu или клавишей F7 в окне чата.
 * Все переключатели сразу сохраняются в config/rut9/config.json.
 */
public final class Rut9SettingsScreen extends Screen {
    private record Opt(String label, Supplier<Boolean> get, Consumer<Boolean> set) {}

    private final Screen parent;
    private final Rut9Config cfg;
    private final List<Opt> opts = new ArrayList<>();

    public Rut9SettingsScreen(Screen parent) {
        super(Text.literal("Русский T9 — настройки"));
        this.parent = parent;
        Rut9Client c = Rut9Client.get();
        this.cfg = c != null ? c.config() : new Rut9Config();

        opts.add(new Opt("Т9 включён", () -> cfg.enabled, v -> cfg.enabled = v));
        opts.add(new Opt("Панель подсказок", () -> cfg.panelVisible, v -> cfg.panelVisible = v));
        opts.add(new Opt("Автозамена опечаток", () -> cfg.autocorrect, v -> cfg.autocorrect = v));
        opts.add(new Opt("Предсказание слов", () -> cfg.predictions, v -> cfg.predictions = v));
        opts.add(new Opt("Самообучение", () -> cfg.learning, v -> cfg.learning = v));
        opts.add(new Opt("Исправлять раскладку", () -> cfg.layoutFix, v -> cfg.layoutFix = v));
        opts.add(new Opt("Заглавная буква", () -> cfg.autoCapitalize, v -> cfg.autoCapitalize = v));
        opts.add(new Opt("Умная пунктуация", () -> cfg.smartPunctuation, v -> cfg.smartPunctuation = v));
        opts.add(new Opt("Точка в конце", () -> cfg.addPeriod, v -> cfg.addPeriod = v));
        opts.add(new Opt("Tab принимает слово", () -> cfg.tabAccepts, v -> cfg.tabAccepts = v));
        opts.add(new Opt("Тёмная тема панели", () -> cfg.darkTheme, v -> cfg.darkTheme = v));
        opts.add(new Opt("Т9 в тексте тикета", () -> cfg.ticketT9, v -> cfg.ticketT9 = v));

        opts.add(new Opt("РП-режим", () -> cfg.rpEnabled, v -> cfg.rpEnabled = v));
        opts.add(new Opt("РП: серый призрак", () -> cfg.rpGhost, v -> cfg.rpGhost = v));
        opts.add(new Opt("РП: автоформат", () -> cfg.rpAutoFormat, v -> cfg.rpAutoFormat = v));
        opts.add(new Opt("РП: орфография", () -> cfg.rpSpellcheck, v -> cfg.rpSpellcheck = v));
        opts.add(new Opt("РП: раскладка", () -> cfg.rpLayoutFix, v -> cfg.rpLayoutFix = v));
        opts.add(new Opt("РП: запоминать выбор", () -> cfg.rpLearn, v -> cfg.rpLearn = v));
        opts.add(new Opt("LLM-подсказки", () -> cfg.llmEnabled, v -> cfg.llmEnabled = v));
    }

    private static final String[] POS_NAMES = {"над строкой ввода", "вверху слева", "вверху справа"};

    private Text posLabel() {
        int i = Math.max(0, Math.min(POS_NAMES.length - 1, cfg.panelPosition));
        return Text.literal("Положение подсказок: " + POS_NAMES[i]);
    }

    private static Text label(Opt o) {
        boolean on = o.get().get();
        return Text.literal(o.label() + ": ")
                .append(Text.literal(on ? "вкл" : "выкл").formatted(on ? Formatting.GREEN : Formatting.RED));
    }

    @Override
    protected void init() {
        int n = opts.size();
        int cols = 2;
        while (cols < 4 && ((n + cols - 1) / cols) * 24 > this.height - 118) cols++;
        int gap = 6;
        int bw = Math.max(110, Math.min(190, (this.width - 20 - gap * (cols - 1)) / cols));
        int totalW = cols * bw + (cols - 1) * gap;
        int x0 = (this.width - totalW) / 2;
        int rows = (n + cols - 1) / cols;

        for (int i = 0; i < n; i++) {
            Opt o = opts.get(i);
            int col = i / rows, row = i % rows;
            int x = x0 + col * (bw + gap), y = 34 + row * 24;
            this.addDrawableChild(ButtonWidget.builder(label(o), b -> {
                o.set().accept(!o.get().get());
                cfg.save();
                b.setMessage(label(o));
            }).dimensions(x, y, bw, 20).build());
        }

        this.addDrawableChild(ButtonWidget.builder(posLabel(), b -> {
            cfg.panelPosition = (cfg.panelPosition + 1) % POS_NAMES.length;
            cfg.save();
            b.setMessage(posLabel());
        }).dimensions(this.width / 2 - 154, this.height - 66, 308, 20).build());

        int by = this.height - 28;
        this.addDrawableChild(ButtonWidget.builder(Text.literal("Очистить личный словарь"), b -> {
            Rut9Client c = Rut9Client.get();
            if (c != null) c.engine().resetUser();
            b.setMessage(Text.literal("Личный словарь очищен"));
        }).dimensions(this.width / 2 - 154, by, 150, 20).build());
        this.addDrawableChild(ButtonWidget.builder(Text.literal("Готово"), b -> this.close())
                .dimensions(this.width / 2 + 4, by, 150, 20).build());
    }

    @Override
    public void render(DrawContext ctx, int mouseX, int mouseY, float delta) {
        super.render(ctx, mouseX, mouseY, delta);
        String t = this.title.getString();
        ctx.drawText(this.textRenderer, t, (this.width - this.textRenderer.getWidth(t)) / 2, 14, 0xFFFFFFFF, true);
        String hint = "Tab — принять, Вверх/Вниз — вариант, Alt+1..3 — выбрать, F9 — причесать РП, F8 — панель, F7 — это меню";
        String h = this.textRenderer.trimToWidth(hint, this.width - 12);
        ctx.drawText(this.textRenderer, h, (this.width - this.textRenderer.getWidth(h)) / 2, this.height - 42, 0xFF9A9A9A, false);
    }

    @Override
    public void close() {
        cfg.save();
        if (this.client != null) this.client.setScreen(parent);
    }
}
