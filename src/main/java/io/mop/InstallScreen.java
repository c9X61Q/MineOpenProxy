package io.mop;

import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.client.multiplayer.resolver.ServerAddress;
import java.nio.file.Path;
import java.util.List;

public final class InstallScreen extends Screen {
    private final Screen parent;
    private final String address;
    private final CoreInstaller core = MineOpenProxy.installer;
    private static boolean busy;
    private static volatile int percent;
    private String status = "也可将下方指定的 GitHub 原始压缩包拖入此页";
    private Button download;

    public static Screen open(Screen parent, String address) {
        return MineOpenProxy.installer.ready() ? new ProxyScreen(parent, address) : new InstallScreen(parent, address);
    }

    private InstallScreen(Screen parent, String address) {
        super(Component.literal("安装 mihomo 核心"));
        this.parent = parent;
        this.address = address;
    }

    @Override protected void init() {
        int x = width / 2 - 135, y = height / 2 + 22;
        download = addRenderableWidget(Button.builder(Component.literal("从 GitHub 下载并安装"), b -> install(null))
                .bounds(x, y, 270, 20).build());
        download.active = core.asset != null && !busy;
        var copy = addRenderableWidget(Button.builder(Component.literal("复制下载链接"), b -> {
            minecraft.keyboardHandler.setClipboard(CoreInstaller.BASE + core.asset.name());
            status = "链接已复制，下载后请直接拖入压缩包";
        }).bounds(x, y + 25, 133, 20).build());
        copy.active = core.asset != null;
        addRenderableWidget(Button.builder(Component.literal("返回"), b -> onClose())
                .bounds(x + 137, y + 25, 133, 20).build());
        if (ServerAddress.isValidAddress(address)) {
            var target = ServerAddress.parseString(address);
            if (MineOpenProxy.assigned(target)) {
                addRenderableWidget(Button.builder(Component.literal("解除此地址的代理绑定，恢复直连"), b -> {
                    try {
                        MineOpenProxy.library.bind(MineOpenProxy.key(target), null);
                        onClose();
                    } catch (java.io.IOException e) { status = "保存失败，请检查配置目录权限"; }
                }).bounds(x, y + 50, 270, 20).build());
            }
        }
    }

    @Override public void onFilesDrop(List<Path> paths) {
        if (paths.size() == 1 && core.asset != null && !busy) install(paths.getFirst());
    }

    private void install(Path file) {
        busy = true;
        percent = 0;
        download.active = false;
        Thread.startVirtualThread(() -> {
            try {
                core.install(file, n -> percent = n);
                minecraft.execute(() -> {
                    busy = false;
                    if (minecraft.gui.screen() instanceof InstallScreen active)
                        minecraft.gui.setScreen(new ProxyScreen(active.parent, active.address));
                });
            } catch (Exception e) {
                minecraft.execute(() -> {
                    busy = false;
                    if (!(minecraft.gui.screen() instanceof InstallScreen active)) return;
                    active.download.active = true;
                    active.status = file == null ? "下载或校验失败，可复制链接手动下载" : "校验失败，请使用下方对应版本的原始压缩包";
                });
            }
        });
    }

    @Override public void extractRenderState(GuiGraphicsExtractor g, int x, int y, float delta) {
        super.extractRenderState(g, x, y, delta);
        int cx = width / 2, cy = height / 2;
        g.centeredText(font, title, cx, cy - 87, 0xffffffff);
        g.centeredText(font, "启用代理前需安装外部核心，直连无需安装", cx, cy - 65, 0xffdddddd);
        g.centeredText(font, "GitHub · MetaCubeX/mihomo · GPL-3.0", cx, cy - 49, 0xffaaccff);
        if (core.asset == null) {
            g.centeredText(font, "当前系统或处理器暂不支持", cx, cy - 20, 0xffffaaaa);
            return;
        }
        g.centeredText(font, busy ? "正在安装 " + percent + "% · 返回后继续" : status, cx, cy - 30, 0xffffdd88);
        g.centeredText(font, core.asset.name(), cx, cy - 14, 0xffffffff);
        g.centeredText(font, "%.1f MiB · SHA-256 校验 · 仅在使用代理时运行".formatted(
                core.asset.size() / 1048576.0), cx, cy + 2, 0xffaaaaaa);
    }

    @Override public void onClose() { minecraft.gui.setScreen(parent); }
}
