package io.mop;

import com.google.gson.JsonObject;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.*;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.multiplayer.resolver.ServerAddress;
import net.minecraft.network.chat.Component;

import java.nio.file.Path;
import java.util.*;
import java.util.concurrent.Future;

public final class ProxyScreen extends Screen {
    private static final Tooltip PROBE_TOOLTIP = Tooltip.create(Component.literal(
            "通过该代理访问 https://www.gstatic.com/generate_204，显示 HTTP 请求耗时"));
    private final Screen parent;
    private final String key;
    private final Library library = MineOpenProxy.library;
    private final List<Row> rows = new ArrayList<>();
    private final Map<Library.NodeId, Future<?>> pending = new HashMap<>();
    private final Map<Library.NodeId, Measurement> results = new HashMap<>();
    private List<Library.NodeInfo> catalogue = List.of(), visible = List.of();
    private EditBox search;
    private Button prev, next, apply, testPage;
    private Library.NodeId choice;
    private String message = "";
    private int page, pages, base, generation;
    private long revision;

    private record Row(Button node, Button test) {}
    private record Measurement(JsonObject settings, OptionalInt delay) {}

    public ProxyScreen(Screen parent, String address) {
        super(Component.literal("服务器代理"));
        this.parent = parent;
        key = ServerAddress.isValidAddress(address) && !address.isBlank()
                ? MineOpenProxy.key(ServerAddress.parseString(address)) : null;
        Library.Route route = key == null ? null : library.route(key);
        if (route != null) choice = route.id();
    }

    private Button button(int x, int y, int w, String label, Runnable action) {
        return addRenderableWidget(Button.builder(Component.literal(label), b -> action.run())
                .bounds(width / 2 - 144 + x, base + y, w, 20).build());
    }

    @Override protected void init() {
        String query = search == null ? "" : search.getValue();
        int count = Math.clamp((height - 144) / 22, 1, 10);
        base = Math.max(0, (height - 144 - 22 * count) / 2);
        button(0, 29, 130, "管理订阅 / 文件", () -> minecraft.gui.setScreen(new SourceScreen(this)));
        testPage = button(134, 29, 75, "测本页", () -> measure(visible));
        testPage.setTooltip(PROBE_TOOLTIP);
        button(213, 29, 75, "恢复直连", () -> { choice = null; refresh(); });
        Component hint = Component.literal("搜索节点或来源");
        search = addRenderableWidget(new EditBox(font, width / 2 - 144, base + 53, 288, 20, hint));
        search.setHint(hint);
        search.setMaxLength(120);
        search.setValue(query);
        rows.clear();
        for (int i = 0; i < count; i++) {
            int slot = i;
            Button node = button(0, 77 + 22 * i, 218, "", () -> {
                choice = visible.get(slot).id();
                refresh();
            });
            Button test = button(222, 77 + 22 * i, 66, "", () -> measure(List.of(visible.get(slot))));
            test.setTooltip(PROBE_TOOLTIP);
            rows.add(new Row(node, test));
        }
        int y = 78 + count * 22;
        prev = button(0, y, 52, "<", () -> { page--; refresh(); });
        next = button(236, y, 52, ">", () -> { page++; refresh(); });
        button(0, y + 44, 140, "取消", this::onClose);
        apply = button(148, y + 44, 140, "保存到此地址", () -> {
            try {
                library.bind(key, choice);
                onClose();
            } catch (Exception ex) { message = "无法保存，请检查配置目录权限和节点"; }
        });
        search.setResponder(s -> { page = 0; refresh(); });
        updateCatalogue();
    }

    private void updateCatalogue() {
        revision = library.revision();
        catalogue = library.nodes();
        results.entrySet().removeIf(e -> !e.getValue().settings.equals(library.node(e.getKey())));
        refresh();
    }

    @Override public void tick() {
        if (revision != library.revision()) updateCatalogue();
    }

    private void refresh() {
        String query = search.getValue().strip().toLowerCase(Locale.ROOT);
        var nodes = catalogue.stream().filter(n -> n.id().name().toLowerCase(Locale.ROOT).contains(query)
                || n.sourceLabel().toLowerCase(Locale.ROOT).contains(query)).toList();
        pages = Math.max(1, Math.ceilDiv(nodes.size(), rows.size()));
        page = Math.clamp(page, 0, pages - 1);
        int start = page * rows.size();
        visible = nodes.subList(start, Math.min(start + rows.size(), nodes.size()));
        prev.active = page > 0;
        next.active = page + 1 < pages;
        apply.active = key != null && (choice == null || library.node(choice) != null);
        testPage.active = pending.isEmpty() && !visible.isEmpty();
        for (int i = 0; i < rows.size(); i++) {
            Row row = rows.get(i);
            row.node.visible = row.test.visible = i < visible.size();
            if (!row.node.visible) continue;
            Library.NodeInfo node = visible.get(i);
            String name = (node.id().equals(choice) ? "✓  " : "") + node.id().name();
            String source = font.plainSubstrByWidth(node.sourceLabel(), 80);
            String label = font.plainSubstrByWidth(name, 196 - font.width(source)) + " · " + source;
            row.node.setMessage(Component.literal(label));
            row.node.setTooltip(Tooltip.create(Component.literal(node.id().name() + " · " + node.sourceLabel())));
            var measured = results.get(node.id());
            String latency = "测速";
            if (pending.containsKey(node.id())) latency = "测速中…";
            else if (measured != null) latency = measured.delay.isPresent() ? measured.delay.getAsInt() + " ms" : "失败";
            row.test.setMessage(Component.literal(latency));
            row.test.active = pending.isEmpty();
        }
    }

    private void measure(List<Library.NodeInfo> nodes) {
        if (nodes.isEmpty() || !pending.isEmpty()) return;
        if (!MineOpenProxy.installer.ready()) {
            message = "请重新打开代理设置并安装 mihomo 核心";
            return;
        }
        message = "";
        int run = ++generation;
        for (Library.NodeInfo node : nodes) {
            Library.NodeId id = node.id();
            JsonObject settings = library.node(id);
            if (settings == null) continue;
            Future<?> test = MineOpenProxy.probe.submit(settings, delay -> minecraft.execute(() -> {
                if (run != generation) return;
                pending.remove(id);
                if (settings.equals(library.node(id))) results.put(id, new Measurement(settings, delay));
                refresh();
            }));
            pending.put(id, test);
        }
        refresh();
    }

    @Override public void onFilesDrop(List<Path> paths) {
        var sources = new SourceScreen(this);
        minecraft.gui.setScreen(sources);
        sources.onFilesDrop(paths);
    }

    private void label(GuiGraphicsExtractor g, String text, int y, int color) {
        g.centeredText(font, font.plainSubstrByWidth(text, 288), width / 2, base + y, color);
    }

    @Override public void extractRenderState(GuiGraphicsExtractor g, int x, int y, float delta) {
        super.extractRenderState(g, x, y, delta);
        label(g, "服务器代理", 2, 0xffffffff);
        label(g, key == null ? "请先返回填写服务器地址" : key, 16, 0xffaaaaaa);
        int footer = 78 + 22 * rows.size();
        if (visible.isEmpty()) label(g, "没有匹配的节点", 82, 0xffaaaaaa);
        label(g, pending.isEmpty() ? (page + 1) + " / " + pages : "待完成 " + pending.size() + " 项",
                footer + 6, 0xffffffff);
        String selection = "当前选择  " + (choice == null ? "直连" : choice.name());
        if (choice != null && library.node(choice) == null) selection = "节点不可用，请重新选择  " + choice.name();
        label(g, message.isEmpty() ? selection : message, footer + 27, 0xffffdd88);
    }

    @Override public void removed() {
        generation++;
        pending.values().forEach(test -> test.cancel(true));
        pending.clear();
        super.removed();
    }

    @Override public void onClose() { minecraft.gui.setScreen(parent); }
}
