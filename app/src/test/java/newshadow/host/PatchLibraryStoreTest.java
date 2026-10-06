package newshadow.host;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;

import shadow.space.api.NativePatch;
import shadow.space.internal.NativePatchFiles;

import static org.junit.Assert.*;

public final class PatchLibraryStoreTest {
    @Rule public final TemporaryFolder temporary = new TemporaryFolder();

    private PatchLibraryStore store() throws IOException {
        return new PatchLibraryStore(new File(temporary.getRoot(), "patches"));
    }

    private Path directory() { return temporary.getRoot().toPath().resolve("patches"); }

    private static byte[] elf(int variant) {
        byte[] bytes = new byte[128];
        ByteBuffer elf = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN);
        elf.putInt(0, 0x464c457f);
        bytes[4] = 2; bytes[5] = 1; bytes[6] = 1;
        elf.putShort(16, (short) 3); elf.putShort(18, (short) 183); elf.putInt(20, 1);
        elf.putLong(32, 64); elf.putShort(52, (short) 64);
        elf.putShort(54, (short) 56); elf.putShort(56, (short) 1);
        elf.putInt(64, 1); elf.putInt(68, 5);
        elf.putLong(96, bytes.length); elf.putLong(104, bytes.length);
        elf.putLong(112, 4096);
        bytes[127] = (byte) variant;
        return bytes;
    }

    @Test public void importPublishesValidatedContentAndSurvivesStoreRecreation() throws Exception {
        assertNull(store().readSelected());
        NativePatch selected = store().importLibrary(new ByteArrayInputStream(elf(1)));
        assertEquals(directory().resolve(selected.getSha256() + ".so").toRealPath().toString(),
                selected.getAbsolutePath());
        assertArrayEquals(elf(1), Files.readAllBytes(new File(selected.getAbsolutePath()).toPath()));
        assertFalse(new File(selected.getAbsolutePath()).canWrite());
        assertEquals(selected.getSha256(), store().readSelected().getSha256());
    }

    @Test public void repeatedContentReusesPayloadAndReplacementRetainsOldBytes() throws Exception {
        NativePatch first = store().importLibrary(new ByteArrayInputStream(elf(1)));
        assertEquals(first.getAbsolutePath(), store().importLibrary(new ByteArrayInputStream(elf(1))).getAbsolutePath());
        NativePatch second = store().importLibrary(new ByteArrayInputStream(elf(2)));
        assertNotEquals(first.getSha256(), second.getSha256());
        assertEquals(second.getSha256(), store().readSelected().getSha256());
        assertArrayEquals(elf(1), Files.readAllBytes(new File(first.getAbsolutePath()).toPath()));
        assertEquals(2, countPayloads());
    }

    @Test public void disableOnlyChangesSelectionAndCanReenableSameBytes() throws Exception {
        NativePatch first = store().importLibrary(new ByteArrayInputStream(elf(1)));
        store().disable();
        assertNull(store().readSelected());
        assertTrue(new File(first.getAbsolutePath()).isFile());
        assertEquals(0, Files.size(directory().resolve("active")));
        assertEquals(first.getAbsolutePath(), store().importLibrary(new ByteArrayInputStream(elf(1))).getAbsolutePath());
    }

    @Test public void malformedElfAndInterruptedInputPreservePreviousSelection() throws Exception {
        NativePatch old = store().importLibrary(new ByteArrayInputStream(elf(1)));
        byte[] metadata = Files.readAllBytes(directory().resolve("active"));
        for (byte[] invalid : new byte[][]{new byte[0], Arrays.copyOf(elf(2), 80), new byte[128]}) {
            assertThrows(IOException.class, () -> store().importLibrary(new ByteArrayInputStream(invalid)));
            assertArrayEquals(metadata, Files.readAllBytes(directory().resolve("active")));
        }
        boolean[] closed = {false};
        InputStream broken = new InputStream() {
            private int left = 10;
            @Override public int read() throws IOException {
                if (left-- > 0) return 1;
                throw new IOException("provider interrupted");
            }
            @Override public void close() { closed[0] = true; }
        };
        assertThrows(IOException.class, () -> store().importLibrary(broken));
        assertTrue(closed[0]);
        assertEquals(old.getSha256(), store().readSelected().getSha256());
        InputStream closeFailure = new ByteArrayInputStream(elf(2)) {
            @Override public void close() throws IOException { throw new IOException("provider close failed"); }
        };
        assertThrows(IOException.class, () -> store().importLibrary(closeFailure));
        assertArrayEquals(metadata, Files.readAllBytes(directory().resolve("active")));
        assertNoTemporaryFiles();
    }

    @Test public void wrongArchitectureAndOversizedInputNeverBecomeActive() throws Exception {
        byte[] wrong = elf(1);
        wrong[18] = 62;
        assertThrows(IOException.class, () -> store().importLibrary(new ByteArrayInputStream(wrong)));
        InputStream oversized = new InputStream() {
            private long left = NativePatchFiles.MAX_BYTES + 1;
            @Override public int read() { return left-- > 0 ? 0 : -1; }
            @Override public int read(byte[] b, int offset, int length) {
                if (left == 0) return -1;
                int count = (int) Math.min(left, length);
                Arrays.fill(b, offset, offset + count, (byte) 0);
                left -= count;
                return count;
            }
        };
        assertThrows(IOException.class, () -> store().importLibrary(oversized));
        assertNull(store().readSelected());
        assertNoTemporaryFiles();
    }

    @Test public void metadataRejectsTraversalTrailingDataUnknownVersionAndOversize() throws Exception {
        store().disable();
        for (String invalid : new String[]{"native-patch-v1\n../../other\n", "native-patch-v2\n",
                "native-patch-v1\n" + "A".repeat(64) + "\nextra", "X".repeat(8193)}) {
            Files.write(directory().resolve("active"), invalid.getBytes(StandardCharsets.US_ASCII));
            assertThrows(IOException.class, () -> store().readSelected());
        }
    }

    @Test public void changedPayloadAndMissingPayloadAreNotReportedAsSelected() throws Exception {
        NativePatch selected = store().importLibrary(new ByteArrayInputStream(elf(1)));
        File payload = new File(selected.getAbsolutePath());
        assertTrue(payload.setWritable(true, true));
        assertThrows(IOException.class, () -> store().readSelected());
        Files.write(payload.toPath(), elf(2));
        assertTrue(payload.setReadOnly());
        assertThrows(IOException.class, () -> store().readSelected());
        assertTrue(payload.setWritable(true, true));
        Files.delete(payload.toPath());
        assertThrows(IOException.class, () -> store().readSelected());
    }

    @Test public void publicationFailureDoesNotReplaceExistingMetadataObject() throws Exception {
        Files.createDirectories(directory().resolve("active"));
        assertThrows(IOException.class, () -> store().importLibrary(new ByteArrayInputStream(elf(1))));
        assertTrue(Files.isDirectory(directory().resolve("active")));
        assertNoTemporaryFiles();
    }

    private long countPayloads() throws IOException {
        try (java.util.stream.Stream<Path> paths = Files.list(directory())) {
            return paths.filter(p -> p.getFileName().toString().endsWith(".so")).count();
        }
    }

    private void assertNoTemporaryFiles() throws IOException {
        try (java.util.stream.Stream<Path> paths = Files.list(directory())) {
            assertFalse(paths.anyMatch(p -> p.getFileName().toString().endsWith(".tmp")));
        }
    }
}
