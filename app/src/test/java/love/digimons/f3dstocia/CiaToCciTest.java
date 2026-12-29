package love.digimons.f3dstocia;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import org.junit.Test;

import java.io.File;
import java.io.RandomAccessFile;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.Files;
import java.security.MessageDigest;
import java.util.Arrays;

public class CiaToCciTest {
    private static final long TITLE_ID = 0x0004000001234567L;
    private static final int TMD_OFFSET = 0x2040;
    private static final int TMD_SIZE = 0xC34;
    private static final int CONTENT_OFFSET = 0x2C80;
    private static final int CONTENT_SIZE = 0x400;

    @Test
    public void recognizesCiaHeader() throws Exception {
        File file = createCia(false, true);
        try {
            assertTrue(CiaToCci.isCia(file));
        } finally {
            file.delete();
        }
    }

    @Test
    public void rebuildsSingleDecryptedApplicationAsCci() throws Exception {
        File input = createCia(false, true);
        File output = File.createTempFile("cia-to-cci-output", ".cci");
        output.delete();
        try {
            CiaToCci.Result result = CiaToCci.convert(input, output, null);
            assertEquals(TITLE_ID, result.titleId);
            assertTrue(result.unsignedHeader);
            try (RandomAccessFile cci = new RandomAccessFile(output, "r")) {
                cci.seek(0x100);
                assertEquals('N', cci.readByte());
                assertEquals('C', cci.readByte());
                assertEquals('S', cci.readByte());
                assertEquals('D', cci.readByte());
                cci.seek(0x120);
                assertEquals(0x20, Integer.reverseBytes(cci.readInt()));
                assertEquals(2, Integer.reverseBytes(cci.readInt()));
                cci.seek(0x4000 + 0x100);
                assertEquals('N', cci.readByte());
                assertEquals('C', cci.readByte());
                assertEquals('C', cci.readByte());
                assertEquals('H', cci.readByte());
            }
        } finally {
            input.delete();
            output.delete();
        }
    }

    @Test
    public void createsSameNcsdContainerWithThreeDsExtension() throws Exception {
        File input = createCia(false, true);
        File output = new File(input.getParentFile(), "cia-to-cci-output-" + System.nanoTime() + ".3ds");
        try {
            CiaToCci.convert(input, output, null);
            assertTrue(output.isFile());
            try (RandomAccessFile image = new RandomAccessFile(output, "r")) {
                image.seek(0x100);
                assertEquals('N', image.readByte());
                assertEquals('C', image.readByte());
                assertEquals('S', image.readByte());
                assertEquals('D', image.readByte());
                image.seek(0x4000 + 0x100);
                assertEquals('N', image.readByte());
                assertEquals('C', image.readByte());
                assertEquals('C', image.readByte());
                assertEquals('H', image.readByte());
            }
        } finally {
            input.delete();
            output.delete();
        }
    }

    @Test
    public void rejectsEncryptedCiaContent() throws Exception {
        File input = createCia(true, true);
        File output = File.createTempFile("cia-to-cci-encrypted", ".cci");
        output.delete();
        try {
            try {
                CiaToCci.convert(input, output, null);
                fail("Encrypted content must be rejected.");
            } catch (java.io.IOException expected) {
                assertTrue(expected.getMessage().contains("cifrado"));
            }
            assertFalse(output.exists());
        } finally {
            input.delete();
            output.delete();
        }
    }

    @Test
    public void rejectsContentWithInvalidHash() throws Exception {
        File input = createCia(false, false);
        File output = File.createTempFile("cia-to-cci-hash", ".cci");
        output.delete();
        try {
            try {
                CiaToCci.convert(input, output, null);
                fail("A mismatched TMD hash must be rejected.");
            } catch (java.io.IOException expected) {
                assertTrue(expected.getMessage().contains("SHA-256"));
            }
            assertFalse(output.exists());
        } finally {
            input.delete();
            output.delete();
        }
    }

    private File createCia(boolean encrypted, boolean validHash) throws Exception {
        File file = File.createTempFile("cia-to-cci-input", ".cia");
        byte[] content = new byte[CONTENT_SIZE];
        content[0x100] = 'N';
        content[0x101] = 'C';
        content[0x102] = 'C';
        content[0x103] = 'H';
        putU32le(content, 0x104, 2);
        putU64le(content, 0x108, TITLE_ID);
        putU32le(content, 0x180, 0x400);
        content[0x18F] = 0x04;

        byte[] tmd = new byte[TMD_SIZE];
        putU32be(tmd, 0, 0x00010004);
        int body = 0x140;
        putU64be(tmd, body + 0x4C, TITLE_ID);
        putU16be(tmd, body + 0x9E, 1);
        int chunk = body + 0xC4 + (64 * 0x24);
        putU32be(tmd, chunk, 0);
        putU16be(tmd, chunk + 4, 0);
        putU16be(tmd, chunk + 6, encrypted ? 1 : 0);
        putU64be(tmd, chunk + 8, CONTENT_SIZE);
        byte[] hash = MessageDigest.getInstance("SHA-256").digest(content);
        if (!validHash) hash[0] ^= 0x7F;
        System.arraycopy(hash, 0, tmd, chunk + 0x10, hash.length);

        int infoRecords = body + 0xC4;
        putU16be(tmd, infoRecords, 0);
        putU16be(tmd, infoRecords + 2, 1);
        byte[] chunkHash = MessageDigest.getInstance("SHA-256")
                .digest(Arrays.copyOfRange(tmd, chunk, chunk + 0x30));
        System.arraycopy(chunkHash, 0, tmd, infoRecords + 4, chunkHash.length);
        byte[] infoHash = MessageDigest.getInstance("SHA-256")
                .digest(Arrays.copyOfRange(tmd, infoRecords, infoRecords + (64 * 0x24)));
        System.arraycopy(infoHash, 0, tmd, body + 0xA4, infoHash.length);

        try (RandomAccessFile cia = new RandomAccessFile(file, "rw")) {
            cia.setLength(CONTENT_OFFSET + CONTENT_SIZE);
            cia.seek(0);
            cia.write(intLe(0x2020));
            cia.seek(0x10);
            cia.write(intLe(TMD_SIZE));
            cia.seek(0x18);
            cia.write(longLe(CONTENT_SIZE));
            cia.seek(0x20);
            cia.writeByte(0x80);
            cia.seek(TMD_OFFSET);
            cia.write(tmd);
            cia.seek(CONTENT_OFFSET);
            cia.write(content);
        }
        return file;
    }

    private static byte[] intLe(long value) {
        return ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt((int) value).array();
    }

    private static byte[] longLe(long value) {
        return ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN).putLong(value).array();
    }

    private static void putU32le(byte[] data, int offset, long value) {
        System.arraycopy(intLe(value), 0, data, offset, 4);
    }

    private static void putU64le(byte[] data, int offset, long value) {
        System.arraycopy(longLe(value), 0, data, offset, 8);
    }

    private static void putU16be(byte[] data, int offset, int value) {
        data[offset] = (byte) (value >>> 8);
        data[offset + 1] = (byte) value;
    }

    private static void putU32be(byte[] data, int offset, long value) {
        data[offset] = (byte) (value >>> 24);
        data[offset + 1] = (byte) (value >>> 16);
        data[offset + 2] = (byte) (value >>> 8);
        data[offset + 3] = (byte) value;
    }

    private static void putU64be(byte[] data, int offset, long value) {
        for (int i = 7; i >= 0; i--) {
            data[offset + i] = (byte) value;
            value >>>= 8;
        }
    }
}
