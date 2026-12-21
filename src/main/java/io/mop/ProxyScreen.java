package io.mop;

import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.*;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.multiplayer.resolver.ServerAddress;
import net.minecraft.network.chat.*;
import net.minecraft.util.FormattedCharSequence;
import java.nio.file.Path;
import java.util.*;

public final class ProxyScreen extends Screen {
    private final Screen parent;
    private final String key;
    private final List<Button> rows = new ArrayList<>();
    private EditBox source, search;
    private Button prev, next, apply, load;
    private String choice, message = "拖入 YAML 文件或粘贴订阅链接，同名节点会更新";
    private int page, pages, base;
    private boolean busy;

    public ProxyScreen(Screen parent, String address) {
        super(Component.literal("服务器代理"));
        this.parent = parent;
        key = ServerAddress.isValidAddress(address) && !address.isBlank()
                ? MineOpenProxy.key(ServerAddress.parseString(address)) : null;
        if (key != null) choice = MineOpenProxy.library.selected(key);
    }

    private Button button(int x, int y, int w, String label, Runnable action) {
        return addRenderableWidget(Button.builder(Component.literal(label), b -> action.run())
                .bounds(width / 2 - 144 + x, base + y, w, 20).build());
    }

    private EditBox field(int y, String hint) {
        var box = new EditBox(font, width / 2 - 144, base + y, 209, 20, Component.literal(hint));
        box.setMaxLength(8192);
        box.setHint(Component.literal(hint));
        return addRenderableWidget(box);
    }

    @Override protected void init() {
        String input = source == null ? "" : source.getValue();
        String query = search == null ? "" : search.getValue();
        int count = Math.clamp((height - 161) / 22, 2, 10);
        base = Math.max(0, (height - 161 - 22 * count) / 2);
        source = field(30, "本地文件路径 / 订阅 URL");
        source.addFormatter((s, i) -> FormattedCharSequence.forward(
                source.getValue().startsWith("http") ? "*".repeat(s.length()) : s, Style.EMPTY));
        source.setValue(input);
        load = button(213, 30, 75, "导入", () -> importSource(source.getValue().strip()));
        load.active = !busy;
        search = field(67, "搜索节点");
        search.setValue(query);
        button(213, 67, 75, "恢复直连", () -> { choice = null; refresh(); });
        rows.clear();
        for (int i = 0; i < count; i++) {
            int slot = i;
            rows.add(button(0, 91 + 22 * i, 288, "", () -> {
                choice = filtered().get(page * rows.size() + slot);
                refresh();
            }));
        }
        int y = 92 + count * 22;
        prev = button(0, y, 52, "<", () -> { page--; refresh(); });
        next = button(236, y, 52, ">", () -> { page++; refresh(); });
        button(0, y + 42, 140, "取消", this::onClose);
        apply = button(148, y + 42, 140, "保存到此地址", () -> {
            try {
                MineOpenProxy.library.bind(key, choice);
                onClose();
            } catch (Exception ex) { message = "无法保存，请检查配置目录权限"; }
        });
        search.setResponder(s -> { page = 0; refresh(); });
        refresh();
    }

    private List<String> filtered() {
        String query = search.getValue().strip().toLowerCase(Locale.ROOT);
        return MineOpenProxy.library.names().stream()
                .filter(n -> n.toLowerCase(Locale.ROOT).contains(query)).toList();
    }

    private void refresh() {
        var names = filtered();
        pages = Math.max(1, Math.ceilDiv(names.size(), rows.size()));
        page = Math.clamp(page, 0, pages - 1);
        prev.active = page > 0;
        next.active = page + 1 < pages;
        apply.active = key != null && !busy;
        for (int i = 0; i < rows.size(); i++) {
            int index = page * rows.size() + i;
            Button row = rows.get(i);
            row.visible = index < names.size();
            if (row.visible) {
                String name = names.get(index);
                row.setMessage(Component.literal((name.equals(choice) ? "✓  " : "") + name));
            }
        }
    }

    @Override public void onFilesDrop(List<Path> paths) {
        if (paths.size() == 1 && !busy) importSource(paths.getFirst().toString());
    }

    private void importSource(String input) {
        if (input.isBlank() || busy) return;
        busy = true;
        load.active = apply.active = false;
        message = "正在读取节点…";
        Thread.startVirtualThread(() -> {
            String result;
            try { result = "已导入 " + MineOpenProxy.library.load(input) + " 个节点"; }
            catch (IllegalArgumentException e) { result = "请检查 YAML，需包含可用的 proxies 节点"; }
            catch (Exception e) { result = "导入失败，请检查路径、订阅或 YAML 格式"; }
            String status = result;
            minecraft.execute(() -> {
                busy = false;
                load.active = true;
                message = status;
                source.setValue("");
                search.setValue("");
                page = 0;
                refresh();
            });
        });
    }

    private void label(GuiGraphicsExtractor g, String text, int y, int color) {
        g.centeredText(font, font.plainSubstrByWidth(text, 288), width / 2, base + y, color);
    }

    @Override public void extractRenderState(GuiGraphicsExtractor g, int x, int y, float delta) {
        super.extractRenderState(g, x, y, delta);
        label(g, "服务器代理", 2, 0xffffffff);
        label(g, key == null ? "请先返回填写服务器地址" : key, 16, 0xffaaaaaa);
        label(g, message, 54, 0xffffdd88);
        int footer = 92 + 22 * rows.size();
        if (!rows.getFirst().visible) label(g, "没有匹配的节点", 100, 0xffaaaaaa);
        label(g, page + 1 + " / " + pages, footer + 6, 0xffffffff);
        label(g, "当前选择  " + (choice == null ? "直连" : choice), footer + 27, 0xff88eecc);
    }

    @Override public void onClose() { minecraft.gui.setScreen(parent); }
}
