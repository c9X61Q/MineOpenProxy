package io.mop;

import java.io.*;
import java.net.*;
import java.nio.file.*;
import java.security.*;
import java.util.*;
import java.util.function.IntConsumer;
import java.util.zip.*;
import static java.nio.file.StandardCopyOption.*;

final class CoreInstaller {
    static final String VERSION = "v1.19.35";
    static final String BASE = "https://github.com/MetaCubeX/mihomo/releases/download/" + VERSION + "/";
    record Asset(String name, int size, String hash) {}
    final Asset asset;
    final Path binary;
    private final Path stamp;
    private volatile boolean installed;

    static Asset platform(String os, String cpu) throws IOException {
        os = os.toLowerCase(Locale.ROOT);
        String system = os.startsWith("windows") ? "windows" : os.startsWith("linux") ? "linux"
                : os.startsWith("mac") || os.startsWith("darwin") ? "darwin" : "unknown";
        String arch = switch (cpu.toLowerCase(Locale.ROOT)) {
            case "amd64", "x86_64", "x64" -> "amd64";
            case "arm64", "aarch64" -> "arm64";
            default -> "unknown";
        };
        Properties assets = new Properties();
        try (var in = CoreInstaller.class.getResourceAsStream("/mop-cores.properties")) {
            assets.load(in);
        }
        String value = assets.getProperty(system + "-" + arch);
        if (value == null) return null;
        String[] fields = value.split(",");
        return new Asset(fields[0], Integer.parseInt(fields[1]), fields[2]);
    }

    CoreInstaller(Path home) throws IOException {
        asset = platform(System.getProperty("os.name"), System.getProperty("os.arch"));
        Path folder = home.resolve("core").resolve(VERSION);
        binary = folder.resolve(File.separatorChar == '\\' ? "mihomo.exe" : "mihomo");
        stamp = folder.resolve("verified.txt");
        if (asset != null && Files.isExecutable(binary) && Files.isRegularFile(stamp)) {
            try { installed = Files.readString(stamp).equals(asset.hash + " " + digest(binary)); }
            catch (IOException ignored) { installed = false; }
        }
    }

    boolean ready() { return installed && Files.isExecutable(binary); }

    private static String digest(Path path) throws IOException {
        try {
            MessageDigest hash = MessageDigest.getInstance("SHA-256");
            try (var stream = new DigestInputStream(Files.newInputStream(path), hash)) {
                stream.transferTo(OutputStream.nullOutputStream());
            }
            return HexFormat.of().formatHex(hash.digest());
        } catch (NoSuchAlgorithmException e) { throw new AssertionError(e); }
    }

    synchronized void install(Path manual, IntConsumer progress) throws IOException {
        if (asset == null) throw new IOException("此平台暂不支持");
        if (ready()) return;
        Path folder = Files.createDirectories(binary.getParent());
        Path archive = Files.createTempFile(folder, "download-", ".tmp");
        try {
            if (manual != null && (!Files.isRegularFile(manual) || Files.size(manual) != asset.size))
                throw new IOException("请拖入页面指定的官方原始压缩包");
            try (InputStream in = manual == null ? download() : Files.newInputStream(manual);
                 OutputStream out = Files.newOutputStream(archive)) {
                byte[] buf = new byte[65536];
                int total = 0;
                for (int n; (n = in.read(buf)) != -1;) {
                    total += n;
                    if (total > asset.size) throw new IOException("文件过大");
                    out.write(buf, 0, n);
                    progress.accept(Math.min(99, (int)(total * 100L / asset.size)));
                }
                if (total != asset.size) throw new IOException("文件不完整");
            }
            if (!asset.hash.equals(digest(archive))) throw new IOException("SHA-256 校验失败");
            Path temp = Files.createTempFile(folder, "core-", ".tmp");
            try {
                try (InputStream raw = Files.newInputStream(archive);
                     InputStream in = unpack(raw, asset.name.endsWith(".zip"));
                     OutputStream out = Files.newOutputStream(temp)) {
                    in.transferTo(out);
                }
                if (!temp.toFile().setExecutable(true, true) && !Files.isExecutable(temp))
                    throw new IOException("无法设置执行权限");
                String marker = asset.hash + " " + digest(temp);
                try { Files.move(temp, binary, ATOMIC_MOVE, REPLACE_EXISTING); }
                catch (AtomicMoveNotSupportedException e) { Files.move(temp, binary, REPLACE_EXISTING); }
                Files.writeString(stamp, marker);
                installed = true;
                progress.accept(100);
            } finally { Files.deleteIfExists(temp); }
        } finally { Files.deleteIfExists(archive); }
    }

    private InputStream download() throws IOException {
        URI uri = URI.create(BASE + asset.name);
        for (int i = 0; i < 5; i++) {
            if (!"https".equals(uri.getScheme()) || uri.getHost() == null ||
                    !(uri.getHost().equals("github.com") || uri.getHost().endsWith(".githubusercontent.com")))
                throw new IOException("下载来源异常");
            var conn = (HttpURLConnection) uri.toURL().openConnection();
            conn.setInstanceFollowRedirects(false);
            conn.setConnectTimeout(15000);
            conn.setReadTimeout(30000);
            conn.setRequestProperty("User-Agent", "MineOpenProxy/1.0");
            int status = conn.getResponseCode();
            if (status == 200) return conn.getInputStream();
            String redirect = conn.getHeaderField("Location");
            conn.disconnect();
            if (redirect == null || status < 300 || status >= 400) throw new IOException("GitHub " + status);
            uri = uri.resolve(redirect);
        }
        throw new IOException("重定向次数过多");
    }

    static InputStream unpack(InputStream raw, boolean windows) throws IOException {
        if (!windows) return new GZIPInputStream(raw);
        var zip = new ZipInputStream(raw);
        for (ZipEntry entry; (entry = zip.getNextEntry()) != null;)
            if (!entry.isDirectory() && entry.getName().endsWith(".exe")) return zip;
        zip.close();
        throw new IOException("未找到核心程序");
    }
}
