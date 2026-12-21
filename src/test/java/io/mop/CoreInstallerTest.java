package io.mop;

import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import java.io.*;
import java.nio.file.*;
import java.util.zip.*;
import static org.junit.jupiter.api.Assertions.*;

class CoreInstallerTest {
    @TempDir Path home;

    @Test void selectAssets() throws Exception {
        for (String system : new String[]{"Mac OS X", "Windows 11", "Linux"}) {
            for (String cpu : new String[]{"aarch64", "amd64"}) {
                var asset = CoreInstaller.platform(system, cpu);
                assertEquals(64, asset.hash().length());
                assertTrue(asset.name().endsWith(system.startsWith("Win") ? ".zip" : ".gz"));
                assertTrue(asset.name().contains(cpu.equals("amd64") ? "amd64-v1-" : "arm64-"));
            }
        }
        assertNull(CoreInstaller.platform("linux", "riscv64"));
    }

    @Test void extractOnlyExecutable() throws Exception {
        var buffer = new ByteArrayOutputStream();
        try (var zip = new ZipOutputStream(buffer)) {
            zip.putNextEntry(new ZipEntry("LICENSE"));
            zip.write(1);
            zip.putNextEntry(new ZipEntry("folder/mihomo.exe"));
            zip.write(2);
        }
        try (var in = CoreInstaller.unpack(new ByteArrayInputStream(buffer.toByteArray()), true)) {
            assertArrayEquals(new byte[]{2}, in.readAllBytes());
        }
    }

    @Test void rejectWrongChecksum() throws Exception {
        var installer = new CoreInstaller(home);
        Assumptions.assumeTrue(installer.asset != null);
        Path invalid = home.resolve("invalid");
        try (var file = new RandomAccessFile(invalid.toFile(), "rw")) {
            file.setLength(installer.asset.size());
        }
        assertThrows(IOException.class, () -> installer.install(invalid, n -> {}));
        assertFalse(Files.exists(installer.binary));
    }

    @Test void verifyOfficialArchiveAndDetectCorruption() throws Exception {
        String file = System.getenv("MIHOMO_TEST_ARCHIVE");
        Assumptions.assumeTrue(file != null);
        var installer = new CoreInstaller(home);
        installer.install(Path.of(file), n -> {});
        assertTrue(new CoreInstaller(home).ready());
        Files.writeString(installer.binary, "changed");
        assertFalse(new CoreInstaller(home).ready());
    }
}
