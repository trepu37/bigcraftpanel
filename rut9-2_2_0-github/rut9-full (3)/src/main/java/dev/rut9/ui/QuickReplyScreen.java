package dev.rut9.ui;

import dev.rut9.Rut9Client;
import dev.rut9.config.Rut9Config;
import dev.rut9.config.WheelConfig;
import dev.rut9.ticket.QuickReplies;
import dev.rut9.ticket.Rules;
import dev.rut9.ticket.TicketBoard;
import dev.rut9.ticket.Tickets;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gl.RenderPipelines;
import net.minecraft.client.gui.Click;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.gui.widget.TextFieldWidget;
import net.minecraft.client.input.KeyInput;
import net.minecraft.client.network.ClientPlayNetworkHandler;
import net.minecraft.text.Text;
import net.minecraft.util.Identifier;
import org.lwjgl.glfw.GLFW;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;

/**
 * Радиальное меню быстрых ответов на тикеты.
 *  - в центре колеса: выбранный тикет (клик по центру — обновить список «/ticket list»);
 *  - справа: список активных тикетов и сообщение игрока (клик по тикету — выбрать и показать текст);
 *  - слева: готовые ответы выбранной категории ИЛИ результаты поиска по правилам (поле вверху слева:
 *    нажмите любую букву и печатайте «нонрп», «флуд», «2 барахолки», «4.5»);
 *  - сектора: мышью, колесом или цифрами; клик/цифра/Enter отправляет «/ticket add <номер> <текст>».
 * Колесо анимировано: выезд при открытии, пульсация подсветки, бегущие дуги по краю и вокруг центра.
 */
public final class QuickReplyScreen extends Screen {
    private static final int Z_BODY = 0, Z_EDGE = 1, Z_CENTER = 2, Z_CENTER_EDGE = 3;
    private static final int ROW_H = 22;
    private static final int HIT_H = 30;
    private static final int T_ROW = 24, T_HEAD = 16;
    private static final double OPEN_MS = 300.0;

    private final Screen parent;
    private final long openedAt = System.currentTimeMillis();

    private List<QuickReplies.Category> cats = List.of();
    private int n = 6;
    private int cx, cy, radius, inner;
    private int[][] runs = new int[0][];

    // колесо на текстуре (config/rut9/wheel.json); если картинки нет — рисуется кодом
    private WheelConfig wc = new WheelConfig();
    private Identifier texId = null;
    private boolean tex = false;
    private double sc = 1.0;           // экранных пикселей на пиксель картинки
    private double hitInner, hitOuter; // зона нажатия, экранные пиксели
    private double decor = 1.0;        // во сколько раз всё изображение шире самого кольца (для отступов)

    private int level = 0;      // 0 — категории, 1 — ответы выбранной категории
    private int openCat = -1;
    private int kbSel = -1;     // выбор с клавиатуры / колеса
    private int kbRow = -1;
    private boolean useKb = false;
    private int lastMx = -1, lastMy = -1;
    private String warn = null;

    // боковые панели
    private int pw = 150;          // ширина боковых колонок
    private TextFieldWidget search;
    private String query = "";
    private List<Rules.Hit> hits = new ArrayList<>();
    private int hitSel = 0;
    private int tScroll = 0;
    private boolean autoListed = false;

    // иконки категорий (assets/rut9/textures/gui/icons.png: 7 плиток 48×48) и «живые» частицы вокруг колеса
    private static final Identifier ICONS = Identifier.tryParse("rut9:textures/gui/icons.png");
    private static final int ICON_T = 48, ICON_COUNT = 7;
    private boolean iconsOk = false;
    private double[][] parts = new double[0][]; // angle, radius(в долях radius), speed, phase, size, light

    public QuickReplyScreen(Screen parent) {
        super(Text.literal("Быстрые ответы"));
        this.parent = parent;
    }

    // ------------------------------------------------------------------ геометрия

    @Override
    protected void init() {
        cats = QuickReplies.load();
        n = cats.size();
        wc = WheelConfig.load();
        Rules.load();
        texId = Identifier.tryParse(wc.texture);
        tex = false;
        try {
            tex = texId != null && this.client != null
                    && this.client.getResourceManager().getResource(texId).isPresent();
        } catch (Exception ignored) {
        }
        cx = this.width / 2;
        decor = tex ? 1.17 : 1.0;
        pw = Math.max(140, Math.min(230, (int) (this.width * 0.26)));
        int cap = tex ? 120 : 112;
        int byH = (Math.min(this.width, this.height) - (tex ? 100 : 70)) / 2;
        int byW = (int) ((this.width - 2 * pw - 28) / (2 * decor));
        int base = Math.max(tex ? 84 : 70, Math.min(cap, Math.min(byH, byW)));
        radius = (int) Math.round(base * wc.scale);
        cy = this.height / 2 - 8;
        if (tex) {
            sc = radius / wc.outerRadius;
            hitInner = wc.innerRadius * sc;
            hitOuter = radius + 1;
            inner = (int) Math.round(hitInner);
        } else {
            inner = (int) (radius * 0.42);
            hitInner = inner + 3;
            hitOuter = radius;
        }
        buildRuns();

        iconsOk = false;
        try {
            iconsOk = ICONS != null && this.client != null
                    && this.client.getResourceManager().getResource(ICONS).isPresent();
        } catch (Exception ignored) {
        }
        Random rnd = new Random(1337);
        parts = new double[16][];
        for (int i = 0; i < parts.length; i++) {
            parts[i] = new double[]{rnd.nextDouble() * 360.0, 1.08 + rnd.nextDouble() * 0.2,
                    (rnd.nextDouble() - 0.5) * 12.0, rnd.nextDouble() * 6.28, 2 + rnd.nextInt(3), rnd.nextInt(2)};
        }

        // поле поиска по правилам (вверху слева)
        search = new TextFieldWidget(this.textRenderer, 6, 8, pw, 16, Text.literal("Поиск правил"));
        search.setMaxLength(60);
        search.setText(query);
        search.setChangedListener(t -> {
            query = t;
            hits = Rules.search(t, 6);
            hitSel = 0;
        });
        this.addDrawableChild(search);
        hits = Rules.search(query, 6);

        Rut9Config cfg = cfgOrNull();
        if (!autoListed && cfg != null && cfg.ticketAutoList && TicketBoard.snapshot().isEmpty()) {
            autoListed = true;
            requestList();
        }
    }

    private static Rut9Config cfgOrNull() {
        Rut9Client c = Rut9Client.get();
        return c != null ? c.config() : null;
    }

    /** Сектор по точке относительно центра. Учитывает только углы, без зазоров. */
    private int sectorOf(double x, double y) {
        double step = 360.0 / n;
        double ang = Math.toDegrees(Math.atan2(y, x));
        double a = ((ang - wc.startAngle + step / 2) % 360 + 360) % 360;
        int s = (int) (a / step);
        return Math.min(s, n - 1);
    }

    private void buildRuns() {
        List<int[]> list = new ArrayList<>();
        double step = 360.0 / n;
        int ext = radius + 2;
        double rIn, rOut, half, edgeFrom;
        if (tex) {
            rIn = hitInner + wc.inset * sc;
            rOut = radius - wc.inset * sc;
            half = Math.max(0.5, wc.gap * sc / 2.0);
            edgeFrom = rOut - 2;
        } else {
            rIn = inner + 3;
            rOut = radius;
            half = 1.6;
            edgeFrom = radius - 3;
        }
        for (int dy = -ext; dy <= ext; dy++) {
            int start = 0, rz = -1, rs = -1;
            for (int dx = -ext; dx <= ext + 1; dx++) {
                int zone = -1, sec = -1;
                if (dx <= ext) {
                    double x = dx + 0.5, y = dy + 0.5;
                    double r = Math.sqrt(x * x + y * y);
                    if (!tex && r <= radius && r < inner - 2) {
                        zone = Z_CENTER;
                    } else if (!tex && r <= radius && r < inner) {
                        zone = Z_CENTER_EDGE;
                    } else if (r >= rIn && r <= rOut) {
                        double ang = Math.toDegrees(Math.atan2(y, x));
                        double a = ((ang - wc.startAngle + step / 2) % 360 + 360) % 360;
                        int s = Math.min((int) (a / step), n - 1);
                        double within = a - s * step;
                        double d = Math.min(within, step - within);
                        if (r * Math.sin(Math.toRadians(d)) >= half) {
                            zone = r >= edgeFrom ? Z_EDGE : Z_BODY;
                            sec = s;
                        }
                    }
                }
                if (zone != rz || sec != rs) {
                    if (rz >= 0) list.add(new int[]{cx + start, cy + dy, dx - start, rz, rs});
                    start = dx;
                    rz = zone;
                    rs = sec;
                }
            }
        }
        runs = list.toArray(new int[0][]);
    }

    // ------------------------------------------------------------------ выбор

    private int hoverSector(int mx, int my) {
        double dx = mx - cx, dy = my - cy;
        double r = Math.sqrt(dx * dx + dy * dy);
        if (r < hitInner || r > hitOuter) return -1;
        return sectorOf(dx, dy);
    }

    private boolean inCenter(int mx, int my) {
        double dx = mx - cx, dy = my - cy;
        return Math.sqrt(dx * dx + dy * dy) < hitInner;
    }

    /** Левая колонка: x, y, ширина. Ответы категории или результаты поиска. */
    private int[] leftRect(int rows, int rowH) {
        int py = Math.max(30, cy - (rows * (rowH + 2)) / 2);
        return new int[]{6, py, pw};
    }

    private boolean searching() { return !query.isBlank(); }

    /** Если в поиске только число (995 или #995) — это номер тикета, а не запрос по правилам. */
    private int ticketQuery() {
        String q = query.strip();
        if (q.startsWith("#") || q.startsWith("№")) q = q.substring(1).strip();
        if (q.length() < 2 || q.length() > 9) return 0;
        for (int i = 0; i < q.length(); i++) if (!Character.isDigit(q.charAt(i))) return 0;
        try { return Integer.parseInt(q); } catch (NumberFormatException e) { return 0; }
    }

    /**
     * Открыть тикет так же, как это делает клик по его строке в чате: берётся команда, запомненная из /ticket list.
     * Если её нет — используется ticketViewCommand из config.json. Опасные команды (закрыть/удалить) не отправляются.
     */
    private void requestView(int id) {
        Rut9Client c = Rut9Client.get();
        String tpl = c != null ? c.config().ticketViewCommand : null;
        if (tpl != null && tpl.strip().equalsIgnoreCase("off")) return;
        if (tpl != null && tpl.strip().equals("ticket view {id}")) tpl = null; // такой команды на сервере нет
        TicketBoard.Entry e = TicketBoard.get(id);
        String cmd = null;
        if (tpl != null && !tpl.isBlank()) cmd = tpl.replace("{id}", String.valueOf(id));
        else if (e != null && e.click != null && !e.click.isBlank()) cmd = e.click;
        if (cmd == null) return;
        cmd = cmd.strip();
        if (cmd.startsWith("/")) cmd = cmd.substring(1);
        String low = cmd.toLowerCase();
        if (low.contains("close") || low.contains("delete") || low.contains("закр") || low.contains("удал")) return;
        TicketBoard.startView(id);
        ClientPlayNetworkHandler h = this.client != null ? this.client.getNetworkHandler() : null;
        if (h != null) h.sendChatCommand(cmd);
    }

    private void pickTicketNumber(int id) {
        if (id <= 0) return;
        TicketBoard.ensure(id);
        Tickets.set(id);
        warn = null;
        requestView(id);
        search.setText("");
        focusSearch(false);
    }

    private int rowAt(int mx, int my) {
        if (searching() || level != 1 || openCat < 0) return -1;
        int rows = cats.get(openCat).replies.size();
        int[] pr = leftRect(rows, ROW_H);
        if (mx < pr[0] || mx >= pr[0] + pr[2]) return -1;
        int i = (my - pr[1]) / (ROW_H + 2);
        if (my < pr[1] || i < 0 || i >= rows) return -1;
        return i;
    }

    private int hitAt(int mx, int my) {
        if (!searching() || hits.isEmpty()) return -1;
        int[] pr = leftRect(hits.size(), HIT_H);
        if (mx < pr[0] || mx >= pr[0] + pr[2]) return -1;
        int i = (my - pr[1]) / (HIT_H + 2);
        if (my < pr[1] || i < 0 || i >= hits.size()) return -1;
        return i;
    }

    // ---- правая колонка: тикеты
    private int rx() { return this.width - pw - 6; }

    private int visibleTicketRows() {
        return Math.max(2, Math.min(6, (this.height - 8 - T_HEAD - 80) / T_ROW));
    }

    private boolean inTicketPanel(int mx, int my) {
        return mx >= rx() && mx < rx() + pw && my >= 8 && my < this.height - 8;
    }

    /** Строка тикета под курсором (индекс в списке) или -1. */
    private int ticketRowAt(int mx, int my, int total) {
        if (mx < rx() || mx >= rx() + pw) return -1;
        int y0 = 8 + T_HEAD;
        if (my < y0) return -1;
        int i = (my - y0) / T_ROW;
        int vis = visibleTicketRows();
        if (i < 0 || i >= vis) return -1;
        int idx = tScroll + i;
        return idx < total ? idx : -1;
    }

    private boolean onRefreshButton(int mx, int my) {
        return mx >= rx() + pw - 62 && mx < rx() + pw && my >= 8 && my < 8 + T_HEAD - 1;
    }

    private void openCategory(int i) {
        if (i < 0 || i >= n) return;
        QuickReplies.Category c = cats.get(i);
        warn = null;
        if (c.replies.size() == 1) {
            send(c.replies.get(0));
            return;
        }
        level = 1;
        openCat = i;
        kbRow = -1;
        useKb = false;
    }

    private void back() {
        if (level == 1) {
            level = 0;
            kbSel = openCat;
            openCat = -1;
            kbRow = -1;
            warn = null;
        } else {
            this.close();
        }
    }

    private void requestList() {
        TicketBoard.startList();
        ClientPlayNetworkHandler h = this.client != null ? this.client.getNetworkHandler() : null;
        if (h != null) h.sendChatCommand("ticket list");
    }

    private void selectTicket(TicketBoard.Entry e) {
        boolean again = Tickets.current() == e.id || e.details.isEmpty();
        Tickets.set(e.id);
        warn = null;
        if (again) requestView(e.id);
    }

    private void send(String text) {
        MinecraftClient mc = this.client;
        if (mc == null) return;
        int id = Tickets.current();
        if (id <= 0) {
            warn = "Тикет не выбран: выберите его в списке справа или командой /t9 ticket N";
            return;
        }
        Rut9Client c = Rut9Client.get();
        String tpl = c != null && c.config().ticketCommand != null && !c.config().ticketCommand.isBlank()
                ? c.config().ticketCommand : "ticket add {id} {text}";
        String base = tpl.replace("{id}", String.valueOf(id));
        if (base.startsWith("/")) base = base.substring(1);
        int room = 256 - (base.length() - "{text}".length());
        if (text.length() > room && room > 1) text = text.substring(0, room - 1).stripTrailing() + "…";
        String cmd = base.replace("{text}", text);
        ClientPlayNetworkHandler h = mc.getNetworkHandler();
        mc.setScreen(null);
        if (h != null) h.sendChatCommand(cmd);
    }

    private void sendHit(int i) {
        if (i < 0 || i >= hits.size()) return;
        Rules.Article a = hits.get(i).article();
        Rut9Client c = Rut9Client.get();
        send(Rules.reply(a, 240));
    }

    // ------------------------------------------------------------------ отрисовка

    private void text(DrawContext ctx, String s, int x, int y, int color) {
        ctx.drawText(this.textRenderer, s, x - this.textRenderer.getWidth(s) / 2, y, color, true);
    }

    /** Бегущая дуга из точек с затухающим хвостом. */
    private void arc(DrawContext ctx, double r, double startDeg, int lenDeg, int rgb, int maxAlpha) {
        for (int i = 0; i <= lenDeg; i++) {
            double ang = Math.toRadians(startDeg + i);
            int a = (int) (maxAlpha * (i / (double) lenDeg));
            if (a < 8) continue;
            int x = cx + (int) Math.round(Math.cos(ang) * r);
            int y = cy + (int) Math.round(Math.sin(ang) * r);
            ctx.fill(x - 1, y - 1, x + 1, y + 1, (a << 24) | rgb);
        }
    }

    private List<String> wrap(String s, int w, int maxLines) {
        List<String> out = new ArrayList<>();
        StringBuilder cur = new StringBuilder();
        for (String word : s.split(" ")) {
            if (word.isEmpty()) continue;
            String t = cur.length() == 0 ? word : cur + " " + word;
            if (this.textRenderer.getWidth(t) > w && cur.length() > 0) {
                out.add(cur.toString());
                cur.setLength(0);
                t = word;
            }
            if (this.textRenderer.getWidth(t) > w) t = this.textRenderer.trimToWidth(t, w);
            cur.setLength(0);
            cur.append(t);
            if (out.size() >= maxLines) break;
        }
        if (cur.length() > 0 && out.size() < maxLines) out.add(cur.toString());
        return out;
    }

    private static int iconIndex(String name, int i) {
        String n = name == null ? "" : name.toLowerCase();
        if (n.contains("приветств")) return 0;
        if (n.contains("помощ")) return 1;
        if (n.contains("тех") || n.contains("поддерж")) return 2;
        if (n.contains("правил")) return 3;
        if (n.contains("жалоб")) return 4;
        if (n.contains("друг")) return 5;
        return Math.floorMod(i, 6);
    }

    private void icon(DrawContext ctx, int idx, int x, int y, int size, boolean lit) {
        if (!iconsOk) return;
        ctx.drawTexture(RenderPipelines.GUI_TEXTURED, ICONS, x, y, (float) (idx * ICON_T), 0f, size, size,
                ICON_T, ICON_T, ICON_T * ICON_COUNT, ICON_T);
    }

    /** Кольцо из точек одного цвета (для мягкого свечения). */
    private void ring(DrawContext ctx, double r, int rgb, int alpha) {
        if (alpha < 6) return;
        int steps = Math.max(90, (int) (r * 2.2));
        for (int i = 0; i < steps; i++) {
            double ang = Math.PI * 2 * i / steps;
            int x = cx + (int) Math.round(Math.cos(ang) * r);
            int y = cy + (int) Math.round(Math.sin(ang) * r);
            ctx.fill(x, y, x + 1, y + 1, (alpha << 24) | rgb);
        }
    }

    private static String cleanIcon(String ic) {
        if (ic == null) return "";
        ic = ic.strip();
        return ic.codePointCount(0, ic.length()) <= 2 ? ic : "";
    }

    @Override
    public void render(DrawContext ctx, int mx, int my, float delta) {
        super.render(ctx, mx, my, delta);

        double tsec = (System.currentTimeMillis() - openedAt) / 1000.0;
        double p = Math.min(1.0, tsec * 1000.0 / OPEN_MS);
        double ease = 1.0 - Math.pow(1.0 - p, 3);
        double pop = 0.55 + 0.45 * ease;       // масштаб колеса при открытии
        boolean opened = p >= 1.0;
        int hl = wc.rgb();

        if (Math.abs(mx - lastMx) > 2 || Math.abs(my - lastMy) > 2) {
            if (lastMx >= 0) useKb = false;
            lastMx = mx;
            lastMy = my;
        }
        int hovSec = hoverSector(mx, my);
        int curSec = (useKb && level == 0) ? kbSel : hovSec;
        int hovRow = rowAt(mx, my);
        int curRow = (useKb && level == 1) ? kbRow : hovRow;

        // фон колеса: текстура (если есть)
        if (tex) {
            int tw0 = (int) Math.round(wc.textureWidth * sc * pop);
            int th0 = (int) Math.round(wc.textureHeight * sc * pop);
            int tx0 = (int) Math.round(cx - wc.centerX * sc * pop);
            int ty0 = (int) Math.round(cy - wc.centerY * sc * pop);
            ctx.drawTexture(RenderPipelines.GUI_TEXTURED, texId, tx0, ty0, 0f, 0f, tw0, th0,
                    wc.textureWidth, wc.textureHeight, wc.textureWidth, wc.textureHeight);
        }

        // кольцо / подсветка секторов (пульсирует)
        if (opened || !tex) {
            double pulse = 0.85 + 0.15 * Math.sin(tsec * 4.2);
            for (int[] r : runs) {
                int zone = r[3], s = r[4];
                boolean open = level == 1 && s == openCat;
                boolean hot = !open && s >= 0 && s == curSec;
                int color;
                if (tex) {
                    if (!(open || hot)) continue;
                    int alpha = (int) ((open ? wc.openAlpha : wc.hoverAlpha) * pulse);
                    if (zone == Z_EDGE) alpha = Math.min(255, alpha + 90);
                    color = (Math.max(0, Math.min(255, alpha)) << 24) | hl;
                } else {
                    switch (zone) {
                        case Z_BODY -> color = open ? 0xF08A4CFF : hot ? 0xE07B3FF0 : 0xB0161022;
                        case Z_EDGE -> color = (open || hot) ? 0xFFE0C8FF : 0xFF5A32C8;
                        case Z_CENTER -> color = 0xD00D0A16;
                        default -> color = 0xFF4B2C9E;
                    }
                }
                ctx.fill(r[0], r[1], r[0] + r[2], r[1] + 1, color);
            }
        }

        // бегущие дуги: по внешнему краю (по часовой) и вокруг центрального круга (против)
        if (p > 0.4) {
            double fade = Math.min(1.0, (p - 0.4) / 0.6);
            double ro = tex ? radius * 1.07 : radius + 5;
            for (int k = 0; k < 3; k++) {
                arc(ctx, ro, tsec * 55.0 + k * 120.0, 55, 0xC9A8FF, (int) (200 * fade));
            }
            double ri = tex ? hitInner * 0.93 : inner - 1;
            for (int k = 0; k < 2; k++) {
                arc(ctx, ri, -tsec * 85.0 + k * 180.0, 42, 0xB892FF, (int) (190 * fade));
            }
        }

        // мягкое пульсирующее свечение и мерцающие частицы вокруг колеса (как в анимации-образце)
        if (tex && p > 0.3) {
            double fade2 = Math.min(1.0, (p - 0.3) / 0.7);
            double glow = 0.5 + 0.5 * Math.sin(tsec * 2.6);
            ring(ctx, radius * 1.03, hl, (int) ((26 + 34 * glow) * fade2));
            ring(ctx, radius * 1.05, hl, (int) ((14 + 22 * glow) * fade2));
            for (double[] q : parts) {
                double ang = Math.toRadians(q[0] + tsec * q[2]);
                double rr = radius * (q[1] + 0.02 * Math.sin(tsec * 1.3 + q[3]));
                int px = cx + (int) Math.round(Math.cos(ang) * rr);
                int py = cy + (int) Math.round(Math.sin(ang) * rr);
                double tw = Math.abs(Math.sin(tsec * 1.7 + q[3]));
                int a = (int) ((60 + 170 * tw) * fade2);
                int sz = (int) q[4];
                int col = q[5] > 0.5 ? 0xB892FF : 0x7B3FF0;
                ctx.fill(px, py, px + sz, py + sz, (a << 24) | col);
            }
        }

        if (p > 0.7) {
            // подписи секторов (текст поверх картинки)
            double step = 360.0 / n;
            double mid = tex
                    ? (wc.labelRadius > 0 ? wc.labelRadius * sc : (hitInner + radius) / 2.0)
                    : (inner + radius) / 2.0;
            for (int i = 0; i < n; i++) {
                double ang = Math.toRadians(wc.startAngle + step * i);
                int tx = cx + (int) Math.round(Math.cos(ang) * mid);
                int ty = cy + (int) Math.round(Math.sin(ang) * mid);
                QuickReplies.Category c = cats.get(i);
                boolean lit = i == curSec || (level == 1 && i == openCat);
                int col = lit ? 0xFFFFFFFF : 0xFFD0C8E8;
                int isz = Math.max(16, Math.min(26, (int) Math.round(radius * 0.2)));
                if (iconsOk) {
                    icon(ctx, iconIndex(c.name, i), tx - isz / 2, ty - isz - 4, isz, lit);
                } else {
                    String ic = cleanIcon(c.icon);
                    if (!ic.isEmpty()) text(ctx, ic, tx, ty - 11, col);
                }
                String nm = this.textRenderer.trimToWidth(c.name, (int) (radius * 0.62));
                text(ctx, nm, tx, ty + 1, col);
                text(ctx, String.valueOf(i + 1), tx, ty + 12, 0xFF8A6AE0);
            }

            // центр: выбранный тикет
            int tid = Tickets.current();
            int cw = Math.max(40, inner * 2 - 8);
            if (iconsOk && inner >= 44) icon(ctx, 6, cx - 9, cy - 34, 18, false);
            if (level == 1 && openCat >= 0) {
                text(ctx, this.textRenderer.trimToWidth(cats.get(openCat).name, cw), cx, cy - 14, 0xFFFFFFFF);
            } else {
                text(ctx, "Тикет", cx, cy - 14, 0xFFD0C8E8);
            }
            if (tid > 0) {
                text(ctx, "#" + tid, cx, cy - 3, 0xFFB892FF);
                int total = TicketBoard.snapshot().size();
                text(ctx, this.textRenderer.trimToWidth("в списке: " + total, cw), cx, cy + 9, 0xFF8A6AE0);
            } else {
                text(ctx, this.textRenderer.trimToWidth("не выбран", cw), cx, cy - 3, 0xFFFF7070);
                text(ctx, this.textRenderer.trimToWidth("выберите справа", cw), cx, cy + 9, 0xFF8A6AE0);
            }
        }

        // ---- левая колонка: поиск по правилам или ответы категории
        String full = null;
        int tq = ticketQuery();
        if (tq > 0) {
            boolean hot = mx >= 6 && mx < 6 + pw && my >= 30 && my < 30 + HIT_H;
            ctx.fill(6, 30, 6 + pw, 30 + HIT_H, hot ? 0xE07B3FF0 : 0xC0141020);
            Gfx.border(ctx, 6, 30, pw, HIT_H, 0xFFE0C8FF);
            ctx.drawText(this.textRenderer, "Выбрать тикет #" + tq, 12, 36, 0xFFFFFFFF, false);
            ctx.drawText(this.textRenderer, this.textRenderer.trimToWidth("Enter или клик — работать с ним", pw - 12), 12, 48, 0xFFB892FF, false);
            full = "Выбрать тикет #" + tq + " и загрузить его сообщение";
        } else if (searching()) {
            if (hits.isEmpty()) {
                ctx.fill(6, 30, 6 + pw, 30 + 22, 0xC0141020);
                Gfx.border(ctx, 6, 30, pw, 22, 0xFF4B2C9E);
                ctx.drawText(this.textRenderer, "Ничего не найдено", 12, 38, 0xFFFF9090, false);
            }
            int[] pr = leftRect(hits.size(), HIT_H);
            for (int i = 0; i < hits.size(); i++) {
                Rules.Article a = hits.get(i).article();
                int ry = pr[1] + i * (HIT_H + 2);
                boolean hot = useKb ? i == hitSel : i == hitAt(mx, my);
                if (i == hitSel && !useKb && hitAt(mx, my) < 0) hot = true;
                ctx.fill(pr[0], ry, pr[0] + pr[2], ry + HIT_H, hot ? 0xE07B3FF0 : 0xC0141020);
                Gfx.border(ctx, pr[0], ry, pr[2], HIT_H, hot ? 0xFFE0C8FF : 0xFF4B2C9E);
                String head = "п. " + a.id + (a.penalty.isEmpty() ? "" : "  " + a.penalty);
                ctx.drawText(this.textRenderer, this.textRenderer.trimToWidth(head, pr[2] - 12),
                        pr[0] + 6, ry + 5, 0xFFB892FF, false);
                ctx.drawText(this.textRenderer, this.textRenderer.trimToWidth(a.title, pr[2] - 12),
                        pr[0] + 6, ry + 17, hot ? 0xFFFFFFFF : 0xFFD8D0F0, false);
                if (hot) full = Rules.reply(a, 240);
            }
        } else if (level == 1 && openCat >= 0) {
            List<String> rep = cats.get(openCat).replies;
            int[] pr = leftRect(rep.size(), ROW_H);
            for (int i = 0; i < rep.size(); i++) {
                int ry = pr[1] + i * (ROW_H + 2);
                boolean hot = i == curRow;
                ctx.fill(pr[0], ry, pr[0] + pr[2], ry + ROW_H, hot ? 0xE07B3FF0 : 0xC0141020);
                Gfx.border(ctx, pr[0], ry, pr[2], ROW_H, hot ? 0xFFE0C8FF : 0xFF4B2C9E);
                ctx.drawText(this.textRenderer, String.valueOf(i + 1), pr[0] + 6, ry + 7, 0xFFB892FF, false);
                String t = this.textRenderer.trimToWidth(rep.get(i), pr[2] - 24);
                ctx.drawText(this.textRenderer, t, pr[0] + 18, ry + 7, hot ? 0xFFFFFFFF : 0xFFD8D0F0, false);
                if (hot) full = rep.get(i);
            }
        }
        if (query.isEmpty() && !search.isFocused()) {
            ctx.drawText(this.textRenderer, "правило или № тикета …", 11, 12, 0xFF7A6A9A, false);
        }

        // ---- правая колонка: тикеты
        drawTicketPanel(ctx, mx, my);

        // подсказка внизу
        String hint;
        if (full != null) hint = full;
        else if (tq > 0) hint = "Enter — выбрать тикет #" + tq;
        else if (searching()) hint = "Enter или клик — отправить пункт  ·  ↑↓ — выбор  ·  Esc — очистить поиск";
        else if (level == 1) hint = "Цифра или клик — отправить  ·  ПКМ — назад";
        else if (inCenter(mx, my)) hint = "Клик по центру — обновить список тикетов";
        else hint = "Колесо мыши или цифры 1–" + n + "  ·  Tab — поле: правило или № тикета  ·  Esc — закрыть";
        int pillY = Math.min(cy + (int) Math.round(radius * decor) + 6, this.height - 24);
        int maxW = this.width - 2 * pw - 24;
        int tw = Math.max(240, Math.min(maxW, this.textRenderer.getWidth(hint) + 24));
        tw = Math.min(tw, this.width - 16);
        int pillX = cx - tw / 2;
        ctx.fill(pillX, pillY, pillX + tw, pillY + 20, 0xCC100C1A);
        Gfx.border(ctx, pillX, pillY, tw, 20, 0xFF4B2C9E);
        String h = this.textRenderer.trimToWidth(hint, tw - 16);
        text(ctx, h, cx, pillY + 6, 0xFFE6E0F5);

        if (warn != null) {
            String w = this.textRenderer.trimToWidth(warn, this.width - 16);
            text(ctx, w, cx, Math.max(6, cy - (int) Math.round(radius * decor) - 14), 0xFFFF7070);
        }
    }

    private void drawTicketPanel(DrawContext ctx, int mx, int my) {
        int x = rx(), w = pw;
        List<TicketBoard.Entry> list = TicketBoard.snapshot();
        int total = list.size();
        int vis = visibleTicketRows();
        tScroll = Math.max(0, Math.min(tScroll, Math.max(0, total - vis)));

        // шапка
        ctx.fill(x, 8, x + w, 8 + T_HEAD - 1, 0xC0141020);
        Gfx.border(ctx, x, 8, w, T_HEAD - 1, 0xFF4B2C9E);
        ctx.drawText(this.textRenderer, "Тикеты (" + total + ")", x + 5, 12, 0xFFE6E0F5, false);
        boolean rh = onRefreshButton(mx, my);
        String rl = TicketBoard.loading() ? "…" : "Обновить";
        int rbx = x + w - 62;
        ctx.fill(rbx, 8, x + w, 8 + T_HEAD - 1, rh ? 0xE07B3FF0 : 0xC02A1E4A);
        Gfx.border(ctx, rbx, 8, 62, T_HEAD - 1, 0xFF4B2C9E);
        ctx.drawText(this.textRenderer, rl, rbx + (62 - this.textRenderer.getWidth(rl)) / 2, 12, 0xFFFFFFFF, false);

        int y0 = 8 + T_HEAD;
        if (total == 0) {
            ctx.fill(x, y0, x + w, y0 + 30, 0xC0141020);
            Gfx.border(ctx, x, y0, w, 30, 0xFF4B2C9E);
            ctx.drawText(this.textRenderer, this.textRenderer.trimToWidth("Нет тикетов.", w - 10), x + 5, y0 + 5, 0xFFB0A8C8, false);
            ctx.drawText(this.textRenderer, this.textRenderer.trimToWidth("Нажмите «Обновить»", w - 10), x + 5, y0 + 16, 0xFF8A6AE0, false);
        }
        int cur = Tickets.current();
        int hov = ticketRowAt(mx, my, total);
        for (int i = 0; i < vis; i++) {
            int idx = tScroll + i;
            if (idx >= total) break;
            TicketBoard.Entry e = list.get(idx);
            int ry = y0 + i * T_ROW;
            boolean sel = e.id == cur, hot = idx == hov;
            int bg = sel ? 0xE06A33D8 : hot ? 0xE07B3FF0 : 0xC0141020;
            ctx.fill(x, ry, x + w, ry + T_ROW - 2, bg);
            Gfx.border(ctx, x, ry, w, T_ROW - 2, sel || hot ? 0xFFE0C8FF : 0xFF4B2C9E);
            ctx.drawText(this.textRenderer, "#" + e.id, x + 5, ry + 3, 0xFFFFFFFF, false);
            String prev = previewOf(e);
            ctx.drawText(this.textRenderer, this.textRenderer.trimToWidth(prev, w - 10), x + 5, ry + 12, 0xFFD0C8E8, false);
        }
        if (total > vis) {
            String sc2 = (tScroll + 1) + "–" + Math.min(total, tScroll + vis) + " из " + total + "  (колесо)";
            ctx.drawText(this.textRenderer, this.textRenderer.trimToWidth(sc2, w - 6), x + 3, y0 + vis * T_ROW, 0xFF7A6A9A, false);
        }

        // сообщение выбранного тикета
        TicketBoard.Entry sel = cur > 0 ? TicketBoard.get(cur) : null;
        int by = y0 + vis * T_ROW + (total > vis ? 11 : 4);
        int bh = this.height - 8 - by;
        if (bh > 26) {
            ctx.fill(x, by, x + w, by + bh, 0xC0141020);
            Gfx.border(ctx, x, by, w, bh, 0xFF4B2C9E);
            ctx.drawText(this.textRenderer, cur > 0 ? "Сообщение · тикет #" + cur : "Сообщение игрока", x + 5, by + 4, 0xFFB892FF, false);
            int maxLines = Math.max(1, (bh - 18) / 10);
            List<String> lines = new ArrayList<>();
            if (sel == null) {
                lines.addAll(wrap(cur > 0 ? "Тикета нет в списке. Нажмите «Обновить» (/ticket list)." : "Выберите тикет в списке.", w - 10, maxLines));
            } else {
                if (!sel.player.isEmpty()) lines.addAll(wrap("Игрок: " + sel.player, w - 10, maxLines));
                if (!sel.details.isEmpty()) {
                    for (String d : sel.details) lines.addAll(wrap(d, w - 10, maxLines));
                } else {
                    lines.addAll(wrap(TicketBoard.loading() ? "Загрузка сообщений…"
                            : (sel.click.isEmpty() ? "Команда открытия тикета не найдена. Нажмите «Обновить»." : "Сообщения не загружены. Кликните по тикету ещё раз."), w - 10, maxLines));
                }
            }
            while (lines.size() > maxLines) lines.remove(lines.size() - 1);
            for (int i = 0; i < lines.size(); i++) {
                ctx.drawText(this.textRenderer, lines.get(i), x + 5, by + 16 + i * 10, 0xFFE6E0F5, false);
            }
        }
    }

    private static String previewOf(TicketBoard.Entry e) {
        if (!e.player.isEmpty()) return e.player;
        String s = !e.details.isEmpty() ? String.join(" ", e.details) : e.line;
        return s == null ? "" : s;
    }

    // ------------------------------------------------------------------ ввод

    private int cycle(int cur, int dir, int size) {
        if (cur < 0) return dir > 0 ? 0 : size - 1;
        return Math.floorMod(cur + dir, size);
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double horizontalAmount, double verticalAmount) {
        int dir = verticalAmount > 0 ? -1 : 1;
        if (inTicketPanel((int) mouseX, (int) mouseY)) {
            tScroll = Math.max(0, tScroll + dir);
            return true;
        }
        useKb = true;
        if (searching() && !hits.isEmpty()) hitSel = cycle(hitSel, dir, hits.size());
        else if (level == 1 && openCat >= 0) kbRow = cycle(kbRow, dir, cats.get(openCat).replies.size());
        else kbSel = cycle(kbSel, dir, n);
        return true;
    }

    private void focusSearch(boolean on) {
        search.setFocused(on);
        this.setFocused(on ? search : null);
    }

    @Override
    public boolean keyPressed(KeyInput input) {
        int k = input.key();
        boolean typing = search != null && search.isFocused();

        if (k == GLFW.GLFW_KEY_ESCAPE) {
            if (searching()) {
                search.setText("");
                focusSearch(false);
            } else if (typing) {
                focusSearch(false);
            } else {
                this.close();
            }
            return true;
        }

        if (typing) {
            if (k == GLFW.GLFW_KEY_ENTER || k == GLFW.GLFW_KEY_KP_ENTER) {
                int tq = ticketQuery();
                if (tq > 0) pickTicketNumber(tq);
                else if (!hits.isEmpty()) sendHit(Math.max(0, Math.min(hitSel, hits.size() - 1)));
                return true;
            }
            if ((k == GLFW.GLFW_KEY_UP || k == GLFW.GLFW_KEY_DOWN) && !hits.isEmpty()) {
                hitSel = cycle(hitSel, k == GLFW.GLFW_KEY_UP ? -1 : 1, hits.size());
                useKb = true;
                return true;
            }
            if (k == GLFW.GLFW_KEY_BACKSPACE && query.isEmpty()) {
                focusSearch(false);
                return true;
            }
            return super.keyPressed(input); // всё остальное — в поле поиска
        }

        // Tab — перейти в поле (там можно ввести номер тикета или запрос по правилам)
        if (k == GLFW.GLFW_KEY_TAB) {
            focusSearch(true);
            return true;
        }

        // любая буква начинает поиск по правилам (сам символ придёт следом в поле)
        if (k >= GLFW.GLFW_KEY_A && k <= GLFW.GLFW_KEY_Z && (input.modifiers() & GLFW.GLFW_MOD_CONTROL) == 0) {
            focusSearch(true);
            return true;
        }

        if (k >= GLFW.GLFW_KEY_1 && k <= GLFW.GLFW_KEY_9) {
            int i = k - GLFW.GLFW_KEY_1;
            if (level == 1 && openCat >= 0) {
                List<String> rep = cats.get(openCat).replies;
                if (i < rep.size()) send(rep.get(i));
            } else if (i < n) {
                openCategory(i);
            }
            return true;
        }
        if (k == GLFW.GLFW_KEY_BACKSPACE || k == GLFW.GLFW_KEY_LEFT) {
            back();
            return true;
        }
        if (k == GLFW.GLFW_KEY_UP || k == GLFW.GLFW_KEY_DOWN || k == GLFW.GLFW_KEY_RIGHT) {
            int dir = k == GLFW.GLFW_KEY_UP ? -1 : 1;
            useKb = true;
            if (level == 1 && openCat >= 0) kbRow = cycle(kbRow, dir, cats.get(openCat).replies.size());
            else kbSel = cycle(kbSel, dir, n);
            return true;
        }
        if (k == GLFW.GLFW_KEY_ENTER || k == GLFW.GLFW_KEY_KP_ENTER) {
            if (level == 1 && openCat >= 0) {
                List<String> rep = cats.get(openCat).replies;
                int row = useKb ? kbRow : rowAt(lastMx, lastMy);
                if (row >= 0 && row < rep.size()) send(rep.get(row));
            } else {
                int s = useKb ? kbSel : hoverSector(lastMx, lastMy);
                if (s >= 0) openCategory(s);
            }
            return true;
        }
        return super.keyPressed(input);
    }

    @Override
    public boolean mouseClicked(Click click, boolean doubled) {
        int mx = (int) click.x(), my = (int) click.y();

        // поле поиска
        if (mx >= 6 && mx < 6 + pw && my >= 8 && my < 24) {
            focusSearch(true);
            return true;
        }
        if (search.isFocused() && query.isEmpty()) focusSearch(false);

        if (click.button() == 1) {
            if (searching()) {
                search.setText("");
                focusSearch(false);
            } else {
                back();
            }
            return true;
        }
        if (click.button() != 0) return false;

        // тикеты
        if (inTicketPanel(mx, my)) {
            if (onRefreshButton(mx, my)) {
                requestList();
                return true;
            }
            List<TicketBoard.Entry> list = TicketBoard.snapshot();
            int idx = ticketRowAt(mx, my, list.size());
            if (idx >= 0) selectTicket(list.get(idx));
            return true;
        }
        if (inCenter(mx, my)) {
            requestList();
            return true;
        }

        // номер тикета, набранный в поле
        int tq2 = ticketQuery();
        if (tq2 > 0 && mx >= 6 && mx < 6 + pw && my >= 30 && my < 30 + HIT_H) {
            pickTicketNumber(tq2);
            return true;
        }

        // результаты поиска / ответы
        int hi = hitAt(mx, my);
        if (hi >= 0) {
            sendHit(hi);
            return true;
        }
        if (!searching() && level == 1 && openCat >= 0) {
            int row = rowAt(mx, my);
            if (row >= 0) {
                send(cats.get(openCat).replies.get(row));
                return true;
            }
        }
        int s = hoverSector(mx, my);
        if (s >= 0) {
            openCategory(s);
            return true;
        }
        return true;
    }

    @Override
    public boolean shouldPause() { return false; }

    @Override
    public void close() {
        if (this.client != null) this.client.setScreen(parent);
    }
}
