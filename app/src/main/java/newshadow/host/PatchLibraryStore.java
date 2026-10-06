package newshadow.host;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;

import shadow.space.api.NativePatch;
import shadow.space.internal.NativePatchFiles;

/** Host-owned import storage. Neither importing nor reading the selection executes native code. */
final class PatchLibraryStore {
    private static final String PREFIX = "native-patch-v1\n";
    private static final int MAX_METADATA_BYTES = 8192;
    private final Path directory;

    PatchLibraryStore(File directory) throws IOException {
        File absolute = directory.getAbsoluteFile();
        // Context directories can contain Android's /data/user/0 -> /data/data alias.
        // Resolve that trusted parent, while still refusing a symlink at our own child directory.
        this.directory = absolute.getParentFile().getCanonicalFile().toPath().resolve(absolute.getName());
    }

    NativePatch readSelected() throws IOException {
        if (!Files.exists(directory, LinkOption.NOFOLLOW_LINKS)) return null;
        checkDirectory();
        Path active = directory.resolve("active");
        if (!Files.exists(active, LinkOption.NOFOLLOW_LINKS)) return null;
        requireRegularFile(active);
        if (Files.size(active) > MAX_METADATA_BYTES) throw new IOException("补丁配置超过大小上限");
        byte[] buffer = new byte[MAX_METADATA_BYTES + 1];
        int length = 0;
        try (InputStream input = new FileInputStream(active.toFile())) {
            while (length < buffer.length) {
                int count = input.read(buffer, length, buffer.length - length);
                if (count == -1) break;
                length += count;
            }
        }
        if (length == 0) return null; // Atomically published disabled selection.
        if (length > MAX_METADATA_BYTES) throw new IOException("补丁配置超过大小上限");
        String text = new String(buffer, 0, length, StandardCharsets.US_ASCII);
        if (!text.matches("native-patch-v1\n[0-9A-F]{64}\n"))
            throw new IOException("补丁配置格式无效");
        String sha = text.substring(PREFIX.length(), PREFIX.length() + 64);
        Path payload = directory.resolve(sha + ".so");
        requireRegularFile(payload);
        if (payload.toFile().canWrite()) throw new IOException("已选择的补丁不是只读文件");
        NativePatchFiles.verify(payload.toFile(), sha);
        return new NativePatch(payload.toString(), sha);
    }

    /** Takes ownership of input; caller-provided filenames are intentionally not accepted. */
    NativePatch importLibrary(InputStream input) throws IOException {
        if (input == null) throw new IOException("无法打开所选文件");
        Path staging = null;
        try {
            String sha;
            try (InputStream source = input) {
                prepareDirectory();
                staging = Files.createTempFile(directory, ".import-", ".tmp");
                MessageDigest digest = sha256();
                long total = 0;
                try (FileOutputStream output = new FileOutputStream(staging.toFile())) {
                    // Keep the already-open writable FD; no writable pathname is published as code.
                    if (!staging.toFile().setReadOnly()) throw new IOException("无法将补丁文件设为只读");
                    byte[] buffer = new byte[64 * 1024];
                    int count;
                    while ((count = source.read(buffer)) != -1) {
                        if (count == 0) {
                            int next = source.read();
                            if (next == -1) break;
                            buffer[0] = (byte) next;
                            count = 1;
                        }
                        total += count;
                        if (total > NativePatchFiles.MAX_BYTES) throw new IOException("补丁超过 128 MiB 上限");
                        output.write(buffer, 0, count);
                        digest.update(buffer, 0, count);
                    }
                    output.getFD().sync();
                }
                sha = hex(digest.digest());
            }
            // Closing a remote provider stream can fail too; finish it before activating bytes.
            NativePatchFiles.verify(staging.toFile(), sha);
            Path payload = directory.resolve(sha + ".so");
            if (Files.exists(payload, LinkOption.NOFOLLOW_LINKS)) {
                requireRegularFile(payload);
                NativePatchFiles.verify(payload.toFile(), sha);
                if (!payload.toFile().setReadOnly()) throw new IOException("无法将补丁文件设为只读");
                deleteUnpublished(staging);
                staging = null;
            } else {
                Files.move(staging, payload, StandardCopyOption.ATOMIC_MOVE);
                staging = null;
            }
            // A failed publication leaves the previous selection intact; an unused immutable SO
            // can remain, but is never implicitly activated or removed from a running process.
            publish((PREFIX + sha + "\n").getBytes(StandardCharsets.US_ASCII));
            return new NativePatch(payload.toString(), sha);
        } finally {
            deleteUnpublished(staging);
        }
    }

    void disable() throws IOException {
        prepareDirectory();
        publish(new byte[0]);
    }

    private void publish(byte[] metadata) throws IOException {
        Path temporary = Files.createTempFile(directory, ".selection-", ".tmp");
        try {
            try (FileOutputStream output = new FileOutputStream(temporary.toFile())) {
                output.write(metadata);
                output.getFD().sync();
            }
            Path active = directory.resolve("active");
            if (Files.exists(active, LinkOption.NOFOLLOW_LINKS)) requireRegularFile(active);
            Files.move(temporary, active, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } finally {
            deleteUnpublished(temporary);
        }
    }

    private void prepareDirectory() throws IOException {
        Files.createDirectories(directory);
        checkDirectory();
    }

    private void checkDirectory() throws IOException {
        if (!Files.isDirectory(directory, LinkOption.NOFOLLOW_LINKS)
                || !directory.toRealPath().equals(directory))
            throw new IOException("补丁目录不是独立的真实目录");
    }

    private static void requireRegularFile(Path path) throws IOException {
        if (!Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS))
            throw new IOException("补丁文件不存在或不是普通文件");
    }

    private static void deleteUnpublished(Path path) throws IOException {
        if (path == null || !Files.exists(path, LinkOption.NOFOLLOW_LINKS)) return;
        try {
            Files.delete(path);
        } catch (IOException failure) {
            // Windows JVM tests use the DOS readonly attribute. Only unselected temporary files
            // may be made writable for deletion; selected payloads are never touched here.
            if (!path.toFile().setWritable(true, true)) throw failure;
            Files.delete(path);
        }
    }

    private static MessageDigest sha256() {
        try { return MessageDigest.getInstance("SHA-256"); }
        catch (NoSuchAlgorithmException impossible) { throw new AssertionError(impossible); }
    }

    private static String hex(byte[] bytes) {
        StringBuilder out = new StringBuilder(64);
        for (byte value : bytes) out.append(String.format(java.util.Locale.ROOT, "%02X", value & 255));
        return out.toString();
    }
}
