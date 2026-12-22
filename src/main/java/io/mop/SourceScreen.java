package io.mop;

import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.*;
import net.minecraft.client.gui.screens.ConfirmScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.network.chat.Style;
import net.minecraft.util.FormattedCharSequence;

import java.io.IOException;
import java.nio.file.Path;
import java.util.*;

final class SourceScreen extends Screen {
    private final Screen parent;
    private final Library library = MineOpenProxy.library;
    private final List<Button> rows = new ArrayList<>();
    private List<Library.SourceInfo> sources = List.of();
    private EditBox location, alias;
    private Button add, replace, rename, reload, delete, prev, next;
    private String selected, status = "可拖入 YAML 文件，或输入本地路径或订阅链接";
    private boolean busy;
    private int page, pages, base;

    SourceScreen(Screen parent) {
        super(Component.literal("订阅与文件"));
        this.parent = parent;
    }

    private Button button(int x, int y, int w, String text, Runnable action) {
        return addRenderableWidget(Button.builder(Component.literal(text), b -> action.run())
                .bounds(width / 2 - 144 + x, base + y, w, 20).build());
    }

    @Override protected void init() {
        String input = location == null ? "" : location.getValue();
        int count = Math.clamp((height - 148) / 22, 1, 8);
        base = Math.max(0, (height - 148 - count * 22) / 2);
        Component hint = Component.literal("YAML 路径或订阅 URL");
        location = addRenderableWidget(new EditBox(font, width / 2 - 144, base + 22, 176, 20, hint) {
            @Override protected MutableComponent createNarrationMessage() {
                return isUrl(getValue()) ? Component.literal("已输入订阅链接") : super.createNarrationMessage();
            }
        });
        location.setMaxLength(8192);
        location.setHint(hint);
        location.addFormatter((s, i) -> FormattedCharSequence.forward(
                isUrl(location.getValue()) ? "*".repeat(s.length()) : s, Style.EMPTY));
        location.setValue(input);
        add = button(180, 22, 52, "导入", () -> add(location.getValue()));
        replace = button(236, 22, 52, "替换…", this::confirmReplace);
        replace.setTooltip(Tooltip.create(Component.literal("使用输入框中的路径或链接替换选中来源")));

        rows.clear();
        for (int i = 0; i < count; i++) {
            int slot = i;
            rows.add(button(0, 63 + i * 22, 288, "", () -> {
                selected = sources.get(page * rows.size() + slot).id();
                alias.setValue(current().alias());
                refresh();
            }));
        }
        int y = 63 + count * 22;
        prev = button(0, y, 52, "<", () -> { page--; refresh(); });
        next = button(236, y, 52, ">", () -> { page++; refresh(); });
        Component aliasHint = Component.literal("自定义名称");
        String aliasInput = alias == null ? null : alias.getValue();
        alias = addRenderableWidget(new EditBox(font, width / 2 - 144, base + y + 39, 198, 20, aliasHint));
        alias.setMaxLength(64);
        alias.setHint(aliasHint);
        if (aliasInput != null) alias.setValue(aliasInput);
        rename = button(202, y + 39, 86, "保存名称", this::rename);
        button(0, y + 63, 94, "返回", this::onClose);
        reload = button(98, y + 63, 92, "刷新选中", () -> {
            String id = selected;
            load(() -> library.refresh(id));
        });
        delete = button(194, y + 63, 94, "删除选中…", this::confirmDelete);
        location.setResponder(s -> updateButtons());
        alias.setResponder(s -> updateButtons());
        refresh();
    }

    private static boolean isUrl(String input) {
        String text = input.stripLeading();
        return text.regionMatches(true, 0, "http://", 0, 7)
                || text.regionMatches(true, 0, "https://", 0, 8);
    }

    private Library.SourceInfo current() {
        return sources.stream().filter(source -> source.id().equals(selected)).findFirst().orElse(null);
    }

    private void updateButtons() {
        Library.SourceInfo source = current();
        boolean hasInput = !location.getValue().isBlank();
        location.setEditable(!busy);
        alias.setEditable(!busy && source != null);
        add.active = !busy && hasInput;
        replace.active = !busy && source != null && hasInput;
        rename.active = !busy && source != null && !alias.getValue().strip().equals(source.alias());
        reload.active = !busy && source != null && source.kind() != Library.Kind.LEGACY;
        delete.active = !busy && source != null;
    }

    private void refresh() {
        sources = library.sources();
        pages = Math.max(1, Math.ceilDiv(sources.size(), rows.size()));
        page = Math.clamp(page, 0, pages - 1);
        prev.active = page > 0;
        next.active = page + 1 < pages;
        for (int i = 0; i < rows.size(); i++) {
            int index = page * rows.size() + i;
            Button row = rows.get(i);
            row.visible = index < sources.size();
            row.active = !busy;
            if (!row.visible) continue;
            Library.SourceInfo source = sources.get(index);
            String prefix = (source.id().equals(selected) ? "✓  " : "") + source.kind().label + " · ";
            String suffix = " · " + source.count() + " 个节点";
            String name = font.plainSubstrByWidth(source.label(), 274 - font.width(prefix) - font.width(suffix));
            row.setMessage(Component.literal(prefix + name + suffix));
            row.setTooltip(Tooltip.create(Component.literal(source.label() + " · " + source.detail())));
        }
        updateButtons();
    }

    private void showSelection() {
        var sorted = library.sources();
        for (int i = 0; i < sorted.size(); i++) {
            if (!sorted.get(i).id().equals(selected)) continue;
            page = i / rows.size();
            alias.setValue(sorted.get(i).alias());
            break;
        }
        refresh();
    }

    private void add(String input) {
        if (!input.isBlank()) load(() -> library.add(input));
    }

    private void rename() {
        try {
            library.rename(selected, alias.getValue());
            status = "已保存名称";
            showSelection();
        } catch (IOException ex) { status = "名称保存失败"; }
    }

    private void confirmReplace() {
        String id = selected;
        String input = location.getValue();
        minecraft.gui.setScreen(new ConfirmScreen(ok -> {
            minecraft.gui.setScreen(this);
            if (ok) load(() -> library.replace(id, input));
        }, Component.literal("替换选中的来源？"),
                Component.literal("同名节点保留绑定。新来源缺少的节点会变为不可用。"),
                Component.literal("替换"), Component.literal("取消")));
    }

    private void confirmDelete() {
        String id = selected;
        int count = library.bindings(id);
        String detail = count == 0 ? "来源和导入的节点将从模组中移除。"
                : "有 " + count + " 个地址绑定到此来源。删除后需要为这些地址重新选择节点或恢复直连。";
        minecraft.gui.setScreen(new ConfirmScreen(ok -> {
            if (ok) {
                try {
                    library.remove(id);
                    selected = null;
                    alias.setValue("");
                    status = "已移除来源";
                } catch (IOException ex) { status = "删除失败，请检查配置目录权限"; }
            }
            minecraft.gui.setScreen(this);
        }, Component.literal("删除选中的来源？"), Component.literal(detail),
                Component.literal("删除"), Component.literal("取消")));
    }

    @Override public void onFilesDrop(List<Path> paths) {
        if (paths.size() == 1) add(paths.getFirst().toString());
        else if (!busy) status = "请一次拖入一个 YAML 文件";
    }

    @FunctionalInterface
    private interface LoadSource { Library.Imported get() throws IOException; }

    private void load(LoadSource operation) {
        if (busy) return;
        busy = true;
        status = "正在读取来源…";
        refresh();
        Thread.startVirtualThread(() -> {
            try {
                Library.Imported imported = operation.get();
                minecraft.execute(() -> {
                    busy = false;
                    selected = imported.id();
                    status = "已载入 " + imported.count() + " 个节点";
                    location.setValue("");
                    showSelection();
                });
            } catch (Exception ex) {
                String error = ex instanceof Library.SourceConflict ? ex.getMessage()
                        : "载入失败，请检查路径、链接和 YAML 中的 proxies";
                minecraft.execute(() -> {
                    busy = false;
                    status = error;
                    refresh();
                });
            }
        });
    }

    private void label(GuiGraphicsExtractor g, String text, int y, int color) {
        g.centeredText(font, font.plainSubstrByWidth(text, 288), width / 2, base + y, color);
    }

    @Override public void extractRenderState(GuiGraphicsExtractor g, int x, int y, float delta) {
        super.extractRenderState(g, x, y, delta);
        label(g, "订阅与文件", 2, 0xffffffff);
        label(g, status, 48, 0xffffdd88);
        if (sources.isEmpty()) label(g, "暂无导入来源", 69, 0xffaaaaaa);
        int footer = 63 + rows.size() * 22;
        label(g, (page + 1) + " / " + pages, footer + 6, 0xffffffff);
        var source = current();
        if (source != null) label(g, source.detail(), footer + 25, 0xffaaaaaa);
    }

    @Override public void onClose() { minecraft.gui.setScreen(parent); }
}
