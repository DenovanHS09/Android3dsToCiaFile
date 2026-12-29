package love.digimons.f3dstocia;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.fail;

import org.junit.Test;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.RandomAccessFile;
import java.security.MessageDigest;
import java.util.zip.DataFormatException;
import java.util.zip.Deflater;

public class File3dsTociaTest {

    @Test
    public void decompressRestoresCompressedData() throws Exception {
        byte[] original = "metadata payload used to validate decompression".getBytes("UTF-8");
        Deflater deflater = new Deflater();
        byte[] compressed;
        try {
            deflater.setInput(original);
            deflater.finish();
            byte[] buffer = new byte[256];
            int length = deflater.deflate(buffer);
            compressed = new byte[length];
            System.arraycopy(buffer, 0, compressed, 0, length);
        } finally {
            deflater.end();
        }

        assertArrayEquals(original, File3dsTocia.decompress(compressed));
    }

    @Test
    public void decompressRejectsTruncatedInput() throws Exception {
        byte[] original = new byte[1024];
        Deflater deflater = new Deflater();
        byte[] compressed;
        try {
            deflater.setInput(original);
            deflater.finish();
            byte[] buffer = new byte[256];
            int length = deflater.deflate(buffer);
            compressed = new byte[length - 1];
            System.arraycopy(buffer, 0, compressed, 0, compressed.length);
        } finally {
            deflater.end();
        }

        try {
            File3dsTocia.decompress(compressed);
            fail("Expected truncated compressed data to be rejected.");
        } catch (java.io.IOException | DataFormatException expected) {
            // Expected: incomplete compressed streams must not hang or return partial data.
        }
    }

    @Test
    public void copiesSectionAndUpdatesProvidedDigest() throws Exception {
        byte[] source = new byte[180_000];
        for (int i = 0; i < source.length; i++) {
            source[i] = (byte) (i * 31);
        }

        File input = File.createTempFile("3dsconv-input", ".bin");
        File output = File.createTempFile("3dsconv-output", ".bin");
        try {
            java.nio.file.Files.write(input.toPath(), source);
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            File3dsTocia.rom = new RandomAccessFile(input, "r");
            File3dsTocia.cia = new RandomAccessFile(output, "rw");
            File3dsTocia.tmp1(source.length, digest, null);

            byte[] actual = java.nio.file.Files.readAllBytes(output.toPath());
            assertArrayEquals(source, actual);
            assertArrayEquals(MessageDigest.getInstance("SHA-256").digest(source), digest.digest());
        } finally {
            if (File3dsTocia.rom != null) {
                File3dsTocia.rom.close();
                File3dsTocia.rom = null;
            }
            if (File3dsTocia.cia != null) {
                File3dsTocia.cia.close();
                File3dsTocia.cia = null;
            }
            input.delete();
            output.delete();
        }
    }
}
