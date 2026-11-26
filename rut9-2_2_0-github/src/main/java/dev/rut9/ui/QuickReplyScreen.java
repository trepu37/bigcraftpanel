package dev.rut9.ui;

import dev.rut9.Rut9Client;
import dev.rut9.config.WheelConfig;
import dev.rut9.ticket.QuickReplies;
import dev.rut9.ticket.Tickets;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.Click;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gl.RenderPipelines;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.input.KeyInput;
import net.minecraft.client.network.ClientPlayNetworkHandler;
import net.minecraft.text.Text;
import net.minecraft.util.Identifier;
import org.lwjgl.glfw.GLFW;

import java.util.ArrayList;
import java.util.List;

/**
 * Радиальное меню быстрых ответов на тикеты. Выбор категории — мышью, колесом или цифрой;
 * дальше список готовых ответов, клик или цифра отправляет «/ticket add <номер> <текст>».
 */
public final class QuickReplyScreen extends Screen {
    private static final int Z_BODY = 0, Z_EDGE = 1, Z_CENTER = 2, Z_CENTER_EDGE = 3;
    private static final int ROW_H = 22;

    private final Screen parent;
    private List<QuickReplies.Category> cats = List.of();
    private int n = 6;
    private int cx, cy, radius, inner;
    private int[][] runs = new int[0][];

    // колесо на текстуре (config/rut9/wheel.json); если картинки нет — рисуется кодом
    private WheelConfig wc = new WheelConfig();
    private Identifier texId = null;
    private boolean tex = false;
    private double sc = 1.0;          // экранных пикселей на пиксель картинки
    private double hitInner, hitOuter; // зона нажатия, экранные пиксели
    private double decor = 1.0;       // во сколько раз всё изображение шире самого кольца (для отступов)

    private int level = 0;      // 0 — категории, 1 — ответы выбранной категории
    private int openCat = -1;
    private int kbSel = -1;     // выбор с клавиатуры / колеса
    private int kbRow = -1;
    private boolean useKb = false;
    private int lastMx = -1, lastMy = -1;
    private String warn = null;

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
        texId = Identifier.tryParse(wc.texture);
        tex = false;
        try {
            tex = texId != null && this.client != null
                    && this.client.getResourceManager().getResource(texId).isPresent();
        } catch (Exception ignored) {
        }
        cx = this.width / 2;
        decor = tex ? 1.17 : 1.0;
        int cap = tex ? 120 : 112;
        int base = Math.max(tex ? 84 : 70, Math.min(cap, (Math.min(this.width, this.height) - (tex ? 100 : 70)) / 2));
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

    private int[] panelRect(int rows) {
        int ext = (int) Math.round(radius * decor) + 16;
        int right = this.width - (cx + ext) - 6;
        int left = (cx - ext) - 6;
        boolean useRight = right >= left;
        int pw = Math.min(330, Math.max(150, Math.max(right, left)));
        int px = useRight ? cx + ext : cx - ext - pw;
        int py = Math.max(8, cy - (rows * (ROW_H + 2)) / 2);
        return new int[]{px, py, pw};
    }

    private int rowAt(int mx, int my) {
        if (level != 1 || openCat < 0) return -1;
        int rows = cats.get(openCat).replies.size();
        int[] pr = panelRect(rows);
        if (mx < pr[0] || mx >= pr[0] + pr[2]) return -1;
        int i = (my - pr[1]) / (ROW_H + 2);
        if (my < pr[1] || i < 0 || i >= rows) return -1;
        return i;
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

    private void send(String text) {
        MinecraftClient mc = this.client;
        if (mc == null) return;
        int id = Tickets.current();
        if (id <= 0) {
            warn = "Тикет не выбран. Откройте его (/ticket view N) или введите: /t9 ticket N";
            return;
        }
        Rut9Client c = Rut9Client.get();
        String tpl = c != null && c.config().ticketCommand != null && !c.config().ticketCommand.isBlank()
                ? c.config().ticketCommand : "ticket add {id} {text}";
        String cmd = tpl.replace("{id}", String.valueOf(id)).replace("{text}", text);
        if (cmd.startsWith("/")) cmd = cmd.substring(1);
        ClientPlayNetworkHandler h = mc.getNetworkHandler();
        mc.setScreen(null);
        if (h != null) h.sendChatCommand(cmd);
    }

    // ------------------------------------------------------------------ отрисовка

    private void text(DrawContext ctx, String s, int x, int y, int color) {
        ctx.drawText(this.textRenderer, s, x - this.textRenderer.getWidth(s) / 2, y, color, true);
    }

    @Override
    public void render(DrawContext ctx, int mx, int my, float delta) {
        super.render(ctx, mx, my, delta);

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
            int tw0 = (int) Math.round(wc.textureWidth * sc);
            int th0 = (int) Math.round(wc.textureHeight * sc);
            int tx0 = (int) Math.round(cx - wc.centerX * sc);
            int ty0 = (int) Math.round(cy - wc.centerY * sc);
            ctx.drawTexture(RenderPipelines.GUI_TEXTURED, texId, tx0, ty0, 0f, 0f, tw0, th0,
                    wc.textureWidth, wc.textureHeight, wc.textureWidth, wc.textureHeight);
        }

        // кольцо / подсветка секторов
        int hl = wc.rgb();
        for (int[] r : runs) {
            int zone = r[3], s = r[4];
            boolean open = level == 1 && s == openCat;
            boolean hot = !open && s >= 0 && s == curSec;
            int color;
            if (tex) {
                if (!(open || hot)) continue;
                int alpha = open ? wc.openAlpha : wc.hoverAlpha;
                if (zone == Z_EDGE) alpha = Math.min(255, alpha + 90);
                color = (alpha << 24) | hl;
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
            text(ctx, c.icon, tx, ty - 11, col);
            String nm = this.textRenderer.trimToWidth(c.name, (int) (radius * 0.62));
            text(ctx, nm, tx, ty + 1, col);
            text(ctx, String.valueOf(i + 1), tx, ty + 12, 0xFF8A6AE0);
        }

        // центр
        int tid = Tickets.current();
        int cw = Math.max(40, (int) (inner * 2) - 6);
        if (level == 1 && openCat >= 0) {
            text(ctx, this.textRenderer.trimToWidth(cats.get(openCat).name, cw), cx, cy - 12, 0xFFFFFFFF);
        } else {
            text(ctx, "Выберите", cx, cy - 14, 0xFFFFFFFF);
            text(ctx, this.textRenderer.trimToWidth("быстрый ответ", cw), cx, cy - 4, 0xFFFFFFFF);
        }
        text(ctx, tid > 0 ? "Тикет #" + tid : "Нет тикета", cx, cy + 10, tid > 0 ? 0xFFB892FF : 0xFFFF7070);

        // список ответов
        String full = null;
        if (level == 1 && openCat >= 0) {
            List<String> rep = cats.get(openCat).replies;
            int[] pr = panelRect(rep.size());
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

        // подсказка внизу
        String hint = full != null ? full
                : (level == 1 ? "Цифра или клик — отправить  ·  ПКМ — назад"
                              : "Колесо мыши или цифры 1–" + n + "  ·  Esc — закрыть");
        int pillY = Math.min(cy + (int) Math.round(radius * decor) + 6, this.height - 24);
        int tw = Math.min(this.width - 16, Math.max(260, this.textRenderer.getWidth(hint) + 24));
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

    // ------------------------------------------------------------------ ввод

    private int cycle(int cur, int dir, int size) {
        if (cur < 0) return dir > 0 ? 0 : size - 1;
        return Math.floorMod(cur + dir, size);
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double horizontalAmount, double verticalAmount) {
        int dir = verticalAmount > 0 ? -1 : 1;
        useKb = true;
        if (level == 1 && openCat >= 0) kbRow = cycle(kbRow, dir, cats.get(openCat).replies.size());
        else kbSel = cycle(kbSel, dir, n);
        return true;
    }

    @Override
    public boolean keyPressed(KeyInput input) {
        int k = input.key();
        if (k == GLFW.GLFW_KEY_ESCAPE) {
            this.close();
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
        if (click.button() == 1) {
            back();
            return true;
        }
        if (click.button() != 0) return false;
        if (level == 1 && openCat >= 0) {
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
