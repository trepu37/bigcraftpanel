package dev.rut9;

import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import dev.rut9.config.Rut9Config;
import dev.rut9.engine.T9Engine;
import dev.rut9.rp.RpEngine;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandManager;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback;
import net.fabricmc.fabric.api.client.command.v2.FabricClientCommandSource;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLifecycleEvents;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import dev.rut9.ticket.TicketBoard;
import dev.rut9.ticket.Tickets;
import dev.rut9.ui.QuickReplyScreen;
import dev.rut9.ui.Rut9SettingsScreen;
import net.fabricmc.fabric.api.client.keybinding.v1.KeyBindingHelper;
import net.minecraft.client.option.KeyBinding;
import net.minecraft.client.util.InputUtil;
import net.minecraft.util.Identifier;
import org.lwjgl.glfw.GLFW;
import net.fabricmc.fabric.api.client.message.v1.ClientReceiveMessageEvents;
import net.fabricmc.fabric.api.client.message.v1.ClientSendMessageEvents;
import net.minecraft.text.Text;
import net.minecraft.client.MinecraftClient;
import java.util.function.Consumer;
import java.util.function.Supplier;

public final class Rut9Client implements ClientModInitializer {
    private static Rut9Client instance;

    /** Меню открывается на следующем тике: команда выполняется, пока ещё открыт чат, и чат закрыл бы наше окно. */
    private static volatile boolean menuRequested;

    public static void requestMenu() { menuRequested = true; }

    private static volatile boolean wheelRequested;

    public static void requestWheel() { wheelRequested = true; }

    private KeyBinding quickKey;

    private Rut9Config config;
    private T9Engine engine;

    public static Rut9Client get() { return instance; }

    public Rut9Config config() { return config; }

    public T9Engine engine() { return engine; }

    @Override
    public void onInitializeClient() {
        instance = this;
        config = Rut9Config.load();
        engine = new T9Engine(config);
        engine.initAsync();

        ClientLifecycleEvents.CLIENT_STOPPING.register(client -> engine.shutdown());

        // Клавиша колеса быстрых ответов: по умолчанию не назначена — выберите её в Настройки → Управление.
        KeyBinding.Category category = KeyBinding.Category.create(Identifier.of("rut9", "main"));
        quickKey = KeyBindingHelper.registerKeyBinding(new KeyBinding(
                "key.rut9.quick_replies", InputUtil.Type.KEYSYM, GLFW.GLFW_KEY_UNKNOWN, category));

        ClientTickEvents.END_CLIENT_TICK.register(client -> {
            if (menuRequested) {
                menuRequested = false;
                client.setScreen(new Rut9SettingsScreen(null));
            }
            if (wheelRequested) {
                wheelRequested = false;
                client.setScreen(new QuickReplyScreen(null));
            }
            while (quickKey.wasPressed()) {
                if (client.currentScreen == null && client.player != null) {
                    client.setScreen(new QuickReplyScreen(null));
                }
            }
        });

        // ---- память чата для контекстных подсказок ----
        // Сообщения сервера (на РП-серверах чаще всего приходят как «игровые»), системные строки — без оверлея (action bar).
        ClientReceiveMessageEvents.GAME.register((message, overlay) -> {
            if (!overlay) {
                String line = message.getString();
                Tickets.scanIncoming(line);
                TicketBoard.onLine(line);
                TicketBoard.onRaw(message.toString());
                engine.rp().ctx().addIncoming(line);
            }
        });
        // Подписанные чат-сообщения игроков.
        ClientReceiveMessageEvents.CHAT.register((message, signed, sender, params, ts) -> {
            String line = message.getString();
            Tickets.scanIncoming(line);
            TicketBoard.onLine(line);
            engine.rp().ctx().addIncoming(line);
        });
        // Свои команды: «me достал телефон» -> нужны для связки /me -> /do.
        ClientSendMessageEvents.COMMAND.register(cmd -> {
            Tickets.scanOwn(cmd);
            TicketBoard.onOwnCommand(cmd);
            engine.rp().ctx().addOwnCommand(cmd);
        });

        ClientCommandRegistrationCallback.EVENT.register((dispatcher, registryAccess) -> dispatcher.register(
                ClientCommandManager.literal("t9")
                        .then(toggle("enabled", () -> config.enabled, v -> config.enabled = v))
                        .then(toggle("panel", () -> config.panelVisible, v -> config.panelVisible = v))
                        .then(toggle("autocorrect", () -> config.autocorrect, v -> config.autocorrect = v))
                        .then(toggle("predict", () -> config.predictions, v -> config.predictions = v))
                        .then(toggle("learn", () -> config.learning, v -> config.learning = v))
                        .then(toggle("punctuation", () -> config.smartPunctuation, v -> config.smartPunctuation = v))
                        .then(toggle("period", () -> config.addPeriod, v -> config.addPeriod = v))
                        .then(toggle("capitalize", () -> config.autoCapitalize, v -> config.autoCapitalize = v))
                        .then(toggle("layout", () -> config.layoutFix, v -> config.layoutFix = v))
                        .then(toggle("dark", () -> config.darkTheme, v -> config.darkTheme = v))
                        .then(toggle("tab", () -> config.tabAccepts, v -> config.tabAccepts = v))
                        // ---- РП ----
                        .then(toggle("rp", () -> config.rpEnabled, v -> config.rpEnabled = v))
                        .then(toggle("ghost", () -> config.rpGhost, v -> config.rpGhost = v))
                        .then(toggle("autoformat", () -> config.rpAutoFormat, v -> config.rpAutoFormat = v))
                        .then(toggle("spell", () -> config.rpSpellcheck, v -> config.rpSpellcheck = v))
                        .then(toggle("rplayout", () -> config.rpLayoutFix, v -> config.rpLayoutFix = v))
                        .then(toggle("llm", () -> config.llmEnabled, v -> config.llmEnabled = v))
                        .then(ClientCommandManager.literal("menu").executes(ctx -> {
                            requestMenu();
                            return 1;
                        }))
                        .then(ClientCommandManager.literal("quick").executes(ctx -> {
                            requestWheel();
                            return 1;
                        }))
                        .then(ClientCommandManager.literal("ticket")
                                .then(ClientCommandManager.argument("id", IntegerArgumentType.integer(1)).executes(ctx -> {
                                    int id = IntegerArgumentType.getInteger(ctx, "id");
                                    Tickets.set(id);
                                    ctx.getSource().sendFeedback(Text.literal("T9: текущий тикет #" + id));
                                    return 1;
                                }))
                                .then(ClientCommandManager.literal("clear").executes(ctx -> {
                                    Tickets.set(0);
                                    ctx.getSource().sendFeedback(Text.literal("T9: тикет сброшен"));
                                    return 1;
                                }))
                                .executes(ctx -> {
                                    int id = Tickets.current();
                                    ctx.getSource().sendFeedback(Text.literal(id > 0
                                            ? "T9: текущий тикет #" + id + " (сменить: /t9 ticket <номер>)"
                                            : "T9: тикет не выбран. Укажите: /t9 ticket <номер>"));
                                    return 1;
                                }))
                        .then(ClientCommandManager.literal("reload").executes(ctx -> {
                            Rut9Config fresh = Rut9Config.load(); // подхватить URL/ключ/модель из config.json
                            config.llmUrl = fresh.llmUrl;
                            config.llmApiKey = fresh.llmApiKey;
                            config.llmModel = fresh.llmModel;
                            config.llmDebounceMs = fresh.llmDebounceMs;
                            config.llmTimeoutMs = fresh.llmTimeoutMs;
                            config.llmChatLines = fresh.llmChatLines;
                            config.llmTemperature = fresh.llmTemperature;
                            config.rpChatLines = fresh.rpChatLines;
                            config.polishKey = fresh.polishKey;
                            engine.rp().runAsync(engine.rp()::load); // chains.json / rp_*.txt
                            ctx.getSource().sendFeedback(Text.literal("T9: настройки и РП-данные перезагружены"));
                            return 1;
                        }))
                        .then(ClientCommandManager.literal("llmtest").executes(ctx -> {
                            RpEngine rp = engine.rp();
                            FabricClientCommandSource src = ctx.getSource();
                            if (!rp.llmConfigured()) {
                                src.sendFeedback(Text.literal("T9: LLM выключена или не задан llmUrl (config/rut9/config.json, затем /t9 reload)"));
                                return 0;
                            }
                            src.sendFeedback(Text.literal("T9: проверяю " + rp.llmEndpoint() + " …"));
                            MinecraftClient mc = MinecraftClient.getInstance();
                            rp.runAsync(() -> {
                                String msg;
                                try {
                                    msg = "T9: LLM отвечает: " + rp.llmPing();
                                } catch (Exception e) {
                                    msg = "T9: LLM недоступна (" + e.getClass().getSimpleName() + ": " + e.getMessage() + ")";
                                }
                                final String m = msg;
                                mc.execute(() -> src.sendFeedback(Text.literal(m)));
                            });
                            return 1;
                        }))
                        .then(ClientCommandManager.literal("reset").executes(ctx -> {
                            engine.resetUser();
                            ctx.getSource().sendFeedback(Text.literal("T9: личный словарь очищен"));
                            return 1;
                        }))
                        .executes(ctx -> {
                            ctx.getSource().sendFeedback(Text.literal(
                                    "T9: /t9 <enabled|panel|autocorrect|predict|learn|punctuation|period|capitalize|layout|dark|tab|rp|ghost|autoformat|spell|rplayout|llm|reload|llmtest|reset|menu|quick|ticket>. "
                                            + "F7 — меню, F6 — быстрые ответы, F8 — панель, F9 — причесать РП-строку, Tab — принять, Вверх/Вниз — вариант."));
                            return 1;
                        })));
    }

    private LiteralArgumentBuilder<FabricClientCommandSource> toggle(String name, Supplier<Boolean> get, Consumer<Boolean> set) {
        return ClientCommandManager.literal(name).executes(ctx -> {
            boolean nv = !get.get();
            set.accept(nv);
            config.save();
            ctx.getSource().sendFeedback(Text.literal("T9 " + name + ": " + (nv ? "вкл" : "выкл")));
            return 1;
        });
    }
}
