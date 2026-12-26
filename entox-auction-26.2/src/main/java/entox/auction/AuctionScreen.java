package entox.auction;

import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.sounds.SoundEvents;
import java.util.*;
import java.util.function.Consumer;

public class AuctionScreen extends Screen {
    private static final int COLS = 9, ROWS = 6, SLOT = 18;
    private static int tab = 0;
    private static boolean inventory = false;
    private static String search = "";
    private final Config c = AuctionMod.config;
    private final List<ItemStack> shown = new ArrayList<>();
    private final List<Label> labels = new ArrayList<>();
    private int px, py, pw, ph, scroll = 0;
    private boolean confirmRefund = false, wasRunning;
    private String manualName = "", manualAmount = "";

    private record Label(String text, int x, int y) { }

    private static boolean home = true;
    private final List<Btn> buttons = new ArrayList<>();
    private int hovered = -1;

    private record Btn(String text, int x, int y, int w, int h, boolean active, Runnable action) {
        boolean over(double mx, double my) { return mx >= x && my >= y && mx < x + w && my < y + h; }
    }

    public AuctionScreen() { super(Component.literal("Auktion")); }

    @Override
    protected void init() {
        pw = Math.min(400, width - 8);
        ph = Math.min(226, height - 8);
        px = (width - pw) / 2;
        py = (height - ph) / 2;
        wasRunning = Auction.running;
        labels.clear();
        buttons.clear();
        if (Auction.running || Auction.revealing()) home = false;
        if (home) {
            int w = (pw - 30) / 2;
            add("", px + 10, py + 52, w, 120, false, () -> { Auction.giveaway = false; home = false; tab = 0; });
            add("", px + 20 + w, py + 52, w, 120, false, () -> { Auction.giveaway = true; home = false; tab = 0; });
            return;
        }
        String[] tabs = {"Setup", Auction.giveaway ? "Teilnehmer" : "Leaderboard", "Einstellungen"};
        int tw = (pw - 70) / 3;
        add("« Menü", px + 6, py + 22, 56, 18, false, () -> {
            if (!Auction.running && !Auction.revealing()) home = true;
        });
        for (int i = 0; i < 3; i++) {
            int t = i;
            add(tabs[i], px + 64 + i * tw, py + 22, tw - 2, 18, tab == i, () -> tab = t);
        }
        if (tab == 0) initAuction();
        else if (tab == 1) initBoard();
        else initSettings();
    }

    private void add(String text, int x, int y, int w, int h, boolean active, Runnable action) {
        buttons.add(new Btn(text, x, y, w, h, active, action));
    }

    private void initAuction() {
        box(px + 8, py + 46, 100, search, v -> { search = v; scroll = 0; filter(); }).setHint(Component.literal("Suchen..."));
        button(inventory ? "Inventar" : "Alle Items", px + 110, py + 46, 60, () -> { inventory = !inventory; scroll = 0; });
        int x = px + pw - 90;
        field("Anzahl", x, py + 70, String.valueOf(Auction.amount), v -> Auction.amount = (int) Math.max(1, Math.min(100000, Auction.parse(v))));
        field("Dauer (Sek.)", x, py + 92, String.valueOf(c.duration), v -> c.duration = (int) Math.max(5, Math.min(86400, Auction.parse(v))));
        if (Auction.giveaway) {
            field("Schlüsselwort", x, py + 114, c.keyword, v -> c.keyword = v);
            field("Gewinner (1-5)", x, py + 136, String.valueOf(c.winners), v -> c.winners = (int) Math.max(1, Math.min(5, Auction.parse(v))));
        } else {
        field("Mindestgebot", x, py + 114, String.valueOf(c.minBid), v -> c.minBid = Auction.parse(v));
        field("Sofortkauf (0=aus)", x, py + 136, String.valueOf(c.buyNow), v -> c.buyNow = Auction.parse(v));
        }
        int bx = px + 180, bw = pw - 188;
        if (Auction.running) {
            button("Jetzt beenden", bx, py + 164, bw / 2 - 1, Auction::finish);
            button("Abbrechen", bx + bw / 2 + 1, py + 164, bw / 2 - 1, Auction::cancel);
        } else {
            button(Auction.giveaway ? "▶ GIVEAWAY STARTEN" : "▶ AUKTION STARTEN", bx, py + 164, bw, () -> { Auction.start(); if (Auction.running) tab = 1; });
        }
        filter();
    }

    private void filter() {
        shown.clear();
        String q = search.toLowerCase(Locale.ROOT);
        if (inventory) {
            var inv = minecraft.player.getInventory();
            for (int i = 0; i < inv.getContainerSize(); i++) add(inv.getItem(i).copy(), q);
        } else {
            for (Item item : BuiltInRegistries.ITEM) {
                if (item != Items.AIR) add(new ItemStack(item), q);
            }
        }
    }

    private void add(ItemStack s, String q) {
        if (s.isEmpty()) return;
        if (s.getHoverName().getString().toLowerCase(Locale.ROOT).contains(q)
                || BuiltInRegistries.ITEM.getKey(s.getItem()).toString().contains(q)) shown.add(s);
    }

    private void initBoard() {
        int y = py + ph - 46;
        box(px + 8, y, 100, manualName, v -> manualName = v).setHint(Component.literal("Spieler"));
        if (!Auction.giveaway) box(px + 112, y, 70, manualAmount, v -> manualAmount = v).setHint(Component.literal("Betrag"));
        button("+ Manuell", px + 186, y, 70, () -> {
            if (manualName.isBlank()) return;
            if (Auction.giveaway) Auction.join(manualName.trim());
            else Auction.addPayment(manualName.trim(), Auction.parse(manualAmount));
        });
        if (!Auction.giveaway && !Auction.running && !Auction.ranking().isEmpty()) {
            button(confirmRefund ? "Sicher? Nochmal!" : "Verlierer zurückzahlen", px + 8, y + 22, 160, () -> {
                if (confirmRefund) Auction.refundLosers();
                confirmRefund = !confirmRefund;
            });
        }
    }

    private void initSettings() {
        int w = (pw - 22) / 2, l = px + 8, r = l + w + 6, y = py + 46;
        button("Akzent: " + Config.COLOR_NAMES[Math.floorMod(c.accent, 8)], l, y, w, () -> c.accent = (c.accent + 1) % 8);
        button("Hintergrund: " + Config.BG_NAMES[Math.floorMod(c.background, 6)], l, y + 17, w, () -> c.background = (c.background + 1) % 6);
        button("Deckkraft: " + c.opacity + "%", l, y + 34, w, () -> c.opacity = c.opacity >= 100 ? 50 : c.opacity + 10);
        button("HUD: " + onOff(c.hud), l, y + 51, w, () -> c.hud = !c.hud);
        String[] corners = {"oben links", "oben rechts", "unten links", "unten rechts"};
        button("HUD: " + corners[Math.floorMod(c.hudCorner, 4)], l, y + 68, w, () -> c.hudCorner = (c.hudCorner + 1) % 4);
        button("Sounds: " + onOff(c.sounds), l, y + 85, w, () -> c.sounds = !c.sounds);
        button("Chat-Ansagen: " + onOff(c.announce), r, y, w, () -> c.announce = !c.announce);
        button("Führungs-Ansage: " + onOff(c.announceLeader), r, y + 17, w, () -> c.announceLeader = !c.announceLeader);
        button("Countdown: " + onOff(c.countdown), r, y + 34, w, () -> c.countdown = !c.countdown);
        button("Anti-Snipe: " + c.antiSnipe + "s", r, y + 51, w, () -> c.antiSnipe = c.antiSnipe >= 30 ? 0 : c.antiSnipe + 5);
        button("Leaderboard: Top " + c.leaderboardSize, r, y + 68, w, () -> c.leaderboardSize = c.leaderboardSize >= 8 ? 3 : c.leaderboardSize + 1);
        button("Währung: " + c.currency, r, y + 85, w, () -> c.currency = c.currency.equals("$") ? "€" : c.currency.equals("€") ? " Coins" : "$");
        int fx = px + 90, fw = pw - 98;
        String[] names = {"Titel", "Chat-Präfix", "Zahl-Muster", "Rückzahl-Befehl", "MSG-Muster"};
        String[] values = {c.title, c.prefix, c.pattern, c.refundCommand, c.dmPattern};
        List<Consumer<String>> setters = List.of(v -> c.title = v, v -> c.prefix = v, v -> c.pattern = v, v -> c.refundCommand = v, v -> c.dmPattern = v);
        for (int i = 0; i < 5; i++) {
            labels.add(new Label(names[i], l, y + 109 + i * 13));
            box(fx, y + 106 + i * 13, fw, values[i], setters.get(i)).setHeight(12);
        }
    }

    private static String onOff(boolean b) { return b ? "AN" : "AUS"; }

    private void button(String text, int x, int y, int w, Runnable action) {
        add(text, x, y, w, 16, text.startsWith("▶") || text.endsWith(": AN"), action);
    }

    private EditBox box(int x, int y, int w, String value, Consumer<String> setter) {
        EditBox e = new EditBox(font, x, y, w, 18, Component.empty());
        e.setMaxLength(600);
        e.setValue(value);
        e.setResponder(setter);
        return addRenderableWidget(e);
    }

    private void field(String name, int x, int y, String value, Consumer<String> setter) {
        labels.add(new Label(name, px + 180, y + 5));
        box(x, y, 82, value, setter);
    }

    private int slotAt(double mx, double my) {
        int gx = px + 8, gy = py + 68;
        if (mx < gx || my < gy || mx >= gx + COLS * SLOT || my >= gy + ROWS * SLOT) return -1;
        int i = (scroll + (int) (my - gy) / SLOT) * COLS + (int) (mx - gx) / SLOT;
        return i < shown.size() ? i : -1;
    }

    @Override
    public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
        for (Btn b : buttons) {
            if (b.over(event.x(), event.y())) {
                Auction.play(SoundEvents.UI_BUTTON_CLICK.value(), 1f);
                b.action().run();
                rebuildWidgets();
                return true;
            }
        }
        int i = !home && tab == 0 ? slotAt(event.x(), event.y()) : -1;
        if (i >= 0 && !Auction.running) {
            Auction.item = shown.get(i).copy();
            Auction.play(SoundEvents.ITEM_PICKUP, 1.3f);
            if (inventory) Auction.amount = Auction.item.getCount();
            rebuildWidgets();
            return true;
        }
        return super.mouseClicked(event, doubleClick);
    }

    @Override
    public boolean mouseScrolled(double mx, double my, double sx, double sy) {
        int max = Math.max(0, (shown.size() + COLS - 1) / COLS - ROWS);
        scroll = Math.max(0, Math.min(max, scroll - (int) Math.signum(sy)));
        return true;
    }

    @Override
    public void tick() {
        if (wasRunning != Auction.running) {
            if (!Auction.running) tab = 1;
            rebuildWidgets();
        }
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor g, int mx, int my, float a) {
        int accent = c.accentColor();
        long t = System.currentTimeMillis();
        int pulse = (int) (150 + 105 * Math.sin(t / 400.0));
        int glow = accent & 0x00FFFFFF;
        g.fill(px - 4, py - 4, px + pw + 4, py + ph + 4, 0x33000000 | glow);
        g.fill(px - 2, py - 2, px + pw + 2, py + ph + 2, pulse << 24 | glow);
        g.fill(px, py, px + pw, py + ph, 0xFF000000);
        g.fill(px, py, px + pw, py + ph, c.backgroundColor());
        g.fillGradient(px, py, px + pw, py + 19, 0xAA000000 | glow, 0x22000000 | glow);
        int shine = px + (int) (t / 8 % Math.max(1, pw - 30));
        g.fill(shine, py + 18, shine + 30, py + 19, 0xFFFFFFFF);
        g.centeredText(font, "✦ " + c.title + " ✦", px + pw / 2, py + 6, 0xFFFFFFFF);
        g.text(font, "by Entox_", px + pw - font.width("by Entox_") - 6, py + 6, 0xFFFFFFFF);
        int over = -1;
        for (int i = 0; i < buttons.size(); i++) {
            Btn b = buttons.get(i);
            boolean h = b.over(mx, my);
            if (h) over = i;
            g.fill(b.x(), b.y(), b.x() + b.w(), b.y() + b.h(), h ? 0xFF000000 | glow : 0x55000000 | glow);
            g.fill(b.x() + 1, b.y() + 1, b.x() + b.w() - 1, b.y() + b.h() - 1, b.active() ? 0x99000000 | glow : h ? 0xDD202030 : 0xCC15151F);
            g.centeredText(font, b.text(), b.x() + b.w() / 2, b.y() + (b.h() - 8) / 2, 0xFFFFFFFF);
        }
        if (over != hovered && over >= 0) Auction.play(SoundEvents.NOTE_BLOCK_HAT.value(), 2f);
        hovered = over;
        if (home) {
            g.centeredText(font, "Was möchtest du starten?", px + pw / 2, py + 34, accent);
            int w = (pw - 30) / 2;
            for (int i = 0; i < 2; i++) {
                int cx = px + 10 + i * (w + 10) + w / 2;
                g.item(new ItemStack(i == 0 ? Items.GOLD_INGOT : Items.NETHER_STAR), cx - 8, py + 78);
                g.centeredText(font, i == 0 ? "AUKTION" : "GIVEAWAY", cx, py + 108, accent);
                g.centeredText(font, i == 0 ? "Höchste Summe gewinnt" : "Zufall entscheidet", cx, py + 126, 0xFFAAAAAA);
            }
        } else {
            for (Label l : labels) g.text(font, l.text(), l.x(), l.y(), 0xFFCCCCCC);
            if (tab == 0) drawItems(g, mx, my, accent);
            if (tab == 1 && Auction.giveaway) drawGiveaway(g, accent);
            else if (tab == 1) drawBoard(g, accent);
        }
        super.extractRenderState(g, mx, my, a);
    }

    private void drawGiveaway(GuiGraphicsExtractor g, int accent) {
        String status = Auction.running ? "Läuft: " + Auction.secondsLeft() + "s" : Auction.revealing() ? "Ziehung läuft..." : "Kein Giveaway aktiv";
        g.text(font, status + "  |  " + Auction.entrants.size() + " Teilnehmer", px + 8, py + 46, accent);
        g.fill(px + 8, py + 58, px + pw - 8, py + 80, 0x66000000);
        String big = Auction.revealing() ? "» " + Auction.spinName + " «"
                : !Auction.drawn.isEmpty() ? "★ " + String.join(", ", Auction.drawn) + " ★" : "/msg " + minecraft.player.getGameProfile().name() + " " + c.keyword;
        g.centeredText(font, font.plainSubstrByWidth(big, pw - 24), px + pw / 2, py + 65, accent);
        List<String> names = new ArrayList<>(Auction.entrants);
        int max = 3 * Math.max(0, (ph - 135) / 11);
        for (int i = 0; i < Math.min(max, names.size()); i++) {
            String n = names.get(names.size() - 1 - i);
            g.text(font, n, px + 10 + i % 3 * (pw - 20) / 3, py + 86 + i / 3 * 11, 0xFFFFFFFF);
        }
    }

    private void drawItems(GuiGraphicsExtractor g, int mx, int my, int accent) {
        int hover = slotAt(mx, my);
        for (int n = 0; n < COLS * ROWS; n++) {
            int i = scroll * COLS + n;
            int x = px + 8 + n % COLS * SLOT, y = py + 68 + n / COLS * SLOT;
            boolean selected = i < shown.size() && ItemStack.isSameItemSameComponents(shown.get(i), Auction.item);
            g.fill(x, y, x + 17, y + 17, selected ? accent : i == hover && hover >= 0 ? 0x66FFFFFF : 0x33FFFFFF);
            if (i < shown.size()) g.item(shown.get(i), x + 1, y + 1);
        }
        g.text(font, shown.size() + " Items (Mausrad)", px + 8, py + 180, 0xFF888888);
        if (Auction.item.isEmpty()) {
            g.text(font, "← Item anklicken", px + 180, py + 51, accent);
        } else {
            g.item(Auction.item, px + 180, py + 47);
            g.text(font, font.plainSubstrByWidth(Auction.item.getHoverName().getString(), pw - 210), px + 200, py + 51, accent);
        }
        if (hover >= 0) g.setTooltipForNextFrame(font, shown.get(hover), mx, my);
    }

    private void drawBoard(GuiGraphicsExtractor g, int accent) {
        String status = Auction.running ? "Runde " + Auction.round + " läuft: " + Auction.secondsLeft() + "s"
                : Auction.winner != null ? "Gewinner: " + Auction.winner : "Keine laufende Auktion";
        g.text(font, status, px + 8, py + 46, accent);
        var list = Auction.ranking();
        int rows = Math.min(Math.min(c.leaderboardSize, list.size()), Math.max(0, (ph - 108) / 12));
        int[] medals = {0xFFFFD700, 0xFFC0C0C0, 0xFFCD7F32};
        for (int i = 0; i < rows; i++) {
            var e = list.get(i);
            int y = py + 60 + i * 12;
            int color = e.getValue() < c.minBid ? 0xFF777777 : i < 3 ? medals[i] : 0xFFFFFFFF;
            g.fill(px + 8, y - 1, px + pw - 8, y + 10, 0x22FFFFFF);
            g.text(font, "#" + (i + 1) + "  " + e.getKey(), px + 12, y + 1, color);
            String money = c.money(e.getValue());
            g.text(font, money, px + pw - 12 - font.width(money), y + 1, color);
        }
        if (list.isEmpty()) g.text(font, "Noch keine Zahlungen.", px + 8, py + 62, 0xFF888888);
    }

    @Override
    public void removed() { c.save(); }

    @Override
    public boolean isPauseScreen() { return false; }
}
