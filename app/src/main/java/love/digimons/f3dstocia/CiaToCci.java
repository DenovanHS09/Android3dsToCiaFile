package love.digimons.f3dstocia;

import java.io.EOFException;
import java.io.File;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Arrays;

/**
 * Rebuilds a single-program, unencrypted CIA as a CCI container.
 *
 * This deliberately narrow first implementation rejects encrypted content,
 * non-application titles, multi-content packages and NCCH formats it cannot
 * safely reconstruct. The generated NCSD header is unsigned: it is intended
 * for compatible homebrew/custom-firmware environments, not stock retail
 * verification.
 */
public final class CiaToCci {
    private static final int CIA_HEADER_SIZE = 0x2020;
    private static final int CIA_ALIGNMENT = 0x40;
    private static final int CONTENT_ALIGNMENT = 0x10;
    private static final int MEDIA_UNIT = 0x200;
    private static final int CCI_PARTITION_OFFSET = 0x4000;
    private static final int NCSD_HEADER_SIZE = 0x200;
    private static final int CARD_INFO_SIZE = 0xFF8;
    private static final int CARD_INFO_NCCH_HEADER_OFFSET = 0xEF8;
    private static final int COPY_BUFFER_SIZE = 64 * 1024;

    private CiaToCci() { }

    public interface ProgressListener {
        void onProgress(long completed, long total);
    }

    public static final class Result {
        public final long titleId;
        public final long contentSize;
        public final boolean unsignedHeader;

        Result(long titleId, long contentSize) {
            this.titleId = titleId;
            this.contentSize = contentSize;
            this.unsignedHeader = true;
        }
    }

    public static boolean isCia(File file) throws IOException {
        if (file == null || file.length() < CIA_HEADER_SIZE) return false;
        try (RandomAccessFile input = new RandomAccessFile(file, "r")) {
            return readU32(input, 0) == CIA_HEADER_SIZE;
        }
    }

    public static Result convert(File inputFile, File outputFile,
                                 ProgressListener listener) throws IOException {
        if (inputFile == null || outputFile == null) {
            throw new IOException("Falta el archivo de entrada o de salida.");
        }
        if (inputFile.getCanonicalFile().equals(outputFile.getCanonicalFile())) {
            throw new IOException("El archivo de salida no puede ser el mismo que el de entrada.");
        }

        boolean completed = false;
        boolean createdOutput = false;
        try (RandomAccessFile input = new RandomAccessFile(inputFile, "r")) {
            if (outputFile.exists()) {
                throw new IOException("El archivo de salida ya existe; elige otro nombre para evitar sobrescribirlo.");
            }
            if (!outputFile.createNewFile()) {
                throw new IOException("No se pudo crear el archivo de salida.");
            }
            createdOutput = true;
            try (RandomAccessFile output = new RandomAccessFile(outputFile, "rw")) {
            if (input.length() < CIA_HEADER_SIZE) {
                throw new IOException("El archivo es demasiado pequeño para ser un CIA.");
            }
            if (readU32(input, 0) != CIA_HEADER_SIZE) {
                throw new IOException("La cabecera CIA no es válida.");
            }

            long certSize = readU32(input, 0x08);
            long ticketSize = readU32(input, 0x0C);
            long tmdSize = readU32(input, 0x10);
            long metaSize = readU32(input, 0x14);
            long declaredContentSize = readU64(input, 0x18);
            if (tmdSize <= 0 || declaredContentSize <= 0) {
                throw new IOException("El CIA no contiene metadatos o contenidos.");
            }

            long certOffset = align(CIA_HEADER_SIZE, CIA_ALIGNMENT);
            long ticketOffset = align(checkedAdd(certOffset, certSize), CIA_ALIGNMENT);
            long tmdOffset = align(checkedAdd(ticketOffset, ticketSize), CIA_ALIGNMENT);
            long contentOffset = align(checkedAdd(tmdOffset, tmdSize), CIA_ALIGNMENT);
            long contentEnd = checkedAdd(contentOffset, declaredContentSize);
            long metaOffset = align(contentEnd, CIA_ALIGNMENT);
            if (contentEnd > input.length() || (metaSize > 0 && checkedAdd(metaOffset, metaSize) > input.length())) {
                throw new IOException("Las secciones declaradas exceden el tamaño real del CIA.");
            }

            long signatureType = readU32BigEndian(input, tmdOffset);
            int signedHeaderOffset = tmdHeaderOffset(signatureType);
            if (signedHeaderOffset < 0 || tmdSize < signedHeaderOffset + 0xA0) {
                throw new IOException("El tipo o tamaño de la firma TMD no es compatible.");
            }

            long titleId = readU64BigEndian(input, tmdOffset + signedHeaderOffset + 0x4C);
            if ((titleId >>> 32) != 0x00040000L) {
                throw new IOException("Este CIA no corresponde a una aplicación de usuario compatible.");
            }
            int contentCount = readU16BigEndian(input, tmdOffset + signedHeaderOffset + 0x9E);
            if (contentCount != 1) {
                throw new IOException("Esta primera versión solo admite CIA con un único contenido. Se rechazó el paquete para evitar perder DLC, actualizaciones u otros contenidos.");
            }

            long infoRecordsOffset = tmdOffset + signedHeaderOffset + 0xC4;
            long infoRecordsSize = 64L * 0x24;
            long chunkOffset = infoRecordsOffset + infoRecordsSize;
            if (chunkOffset + 0x30 > tmdOffset + tmdSize) {
                throw new IOException("La tabla de contenidos del TMD está truncada.");
            }
            if (readU16BigEndian(input, infoRecordsOffset) != 0
                    || readU16BigEndian(input, infoRecordsOffset + 2) != contentCount) {
                throw new IOException("Los registros de información del TMD no describen el contenido de forma coherente.");
            }
            byte[] expectedInfoHash = new byte[32];
            input.seek(tmdOffset + signedHeaderOffset + 0xA4);
            input.readFully(expectedInfoHash);
            byte[] actualInfoHash = hashRange(input, infoRecordsOffset, infoRecordsSize);
            if (!MessageDigest.isEqual(expectedInfoHash, actualInfoHash)) {
                throw new IOException("El hash de los registros de información del TMD no coincide.");
            }
            byte[] expectedChunkHash = new byte[32];
            input.seek(infoRecordsOffset + 4);
            input.readFully(expectedChunkHash);
            byte[] actualChunkHash = hashRange(input, chunkOffset, contentCount * 0x30L);
            if (!MessageDigest.isEqual(expectedChunkHash, actualChunkHash)) {
                throw new IOException("El hash de los registros de contenido del TMD no coincide.");
            }
            int contentIndex = readU16BigEndian(input, chunkOffset + 4);
            int contentFlags = readU16BigEndian(input, chunkOffset + 6);
            long contentSize = readU64BigEndian(input, chunkOffset + 8);
            byte[] expectedHash = new byte[32];
            input.seek(chunkOffset + 0x10);
            input.readFully(expectedHash);

            input.seek(0x20 + (contentIndex / 8));
            int indexPresent = input.readUnsignedByte() & (0x80 >>> (contentIndex % 8));
            if (indexPresent == 0) {
                throw new IOException("El índice de contenido no está marcado en la cabecera CIA.");
            }
            if (contentIndex != 0) {
                throw new IOException("El contenido principal no ocupa el índice 0; no se puede reconstruir este CIA con seguridad.");
            }
            if ((contentFlags & 0x0001) != 0) {
                throw new IOException("El contenido del CIA está cifrado. Esta versión no descifra contenidos CIA; no se generó un archivo CCI.");
            }
            if (contentSize < 0x200 || contentSize > declaredContentSize) {
                throw new IOException("El tamaño del contenido principal no es válido.");
            }
            long actualContentOffset = contentOffset;
            long alignedContentEnd = checkedAdd(actualContentOffset, contentSize);
            if (alignedContentEnd > contentEnd) {
                throw new IOException("El contenido principal excede la sección de datos CIA.");
            }

            MessageDigest digest = sha256();
            byte[] buffer = new byte[COPY_BUFFER_SIZE];
            long hashed = 0;
            input.seek(actualContentOffset);
            while (hashed < contentSize) {
                checkCancelled();
                int amount = (int) Math.min(buffer.length, contentSize - hashed);
                input.readFully(buffer, 0, amount);
                digest.update(buffer, 0, amount);
                hashed += amount;
            }
            if (!MessageDigest.isEqual(expectedHash, digest.digest())) {
                throw new IOException("El SHA-256 del contenido no coincide con el TMD. El CIA puede estar dañado.");
            }

            byte[] ncchHeader = new byte[0x200];
            input.seek(actualContentOffset);
            input.readFully(ncchHeader);
            if (ncchHeader[0x100] != 'N' || ncchHeader[0x101] != 'C'
                    || ncchHeader[0x102] != 'C' || ncchHeader[0x103] != 'H') {
                throw new IOException("El contenido principal no es un NCCH válido.");
            }
            long ncchUnits = u32le(ncchHeader, 0x104);
            long ncchSize = checkedMultiply(ncchUnits, MEDIA_UNIT);
            if (ncchSize != contentSize) {
                throw new IOException("El tamaño NCCH no coincide con el tamaño declarado en el TMD.");
            }
            if (u32le(ncchHeader, 0x180) == 0) {
                throw new IOException("El contenido es un CFA y no un ejecutable CXI. No se puede reconstruir como juego de cartucho.");
            }
            if ((ncchHeader[0x18F] & 0x04) == 0) {
                throw new IOException("El NCCH está cifrado. No se puede garantizar un CCI funcional sin las claves adecuadas.");
            }
            byte[] ncchTitleId = Arrays.copyOfRange(ncchHeader, 0x108, 0x110);
            byte[] tmdTitleId = longToBigEndian(titleId);
            if (!Arrays.equals(ncchTitleId, reverse(tmdTitleId))) {
                throw new IOException("El Title ID del NCCH no coincide con el del TMD.");
            }

            long paddedContentSize = align(contentSize, MEDIA_UNIT);
            long outputLength = checkedAdd(CCI_PARTITION_OFFSET, paddedContentSize);
            if (outputLength > Integer.MAX_VALUE * 8L) {
                throw new IOException("El CCI resultante excede el límite de tamaño admitido.");
            }

            long mediaSize = selectMediaSize(outputLength);
            byte[] ncsd = new byte[NCSD_HEADER_SIZE];
            ncsd[0x100] = 'N'; ncsd[0x101] = 'C'; ncsd[0x102] = 'S'; ncsd[0x103] = 'D';
            putU32le(ncsd, 0x104, mediaSize / MEDIA_UNIT);
            System.arraycopy(ncchHeader, 0x108, ncsd, 0x108, 8);
            putU32le(ncsd, 0x120, CCI_PARTITION_OFFSET / MEDIA_UNIT);
            putU32le(ncsd, 0x124, paddedContentSize / MEDIA_UNIT);
            ncsd[0x188 + 3] = 0x02; // no external card device
            ncsd[0x188 + 4] = 0x01; // CTR platform
            ncsd[0x188 + 5] = 0x01; // Card1 media
            System.arraycopy(ncchHeader, 0x108, ncsd, 0x190, 8);

            byte[] cardInfo = new byte[CARD_INFO_SIZE];
            putU32le(cardInfo, 0, 0xFFFFFFFFL); // no writable region
            putU64le(cardInfo, 0xF8, outputLength);
            System.arraycopy(ncchHeader, 0, cardInfo,
                    CARD_INFO_NCCH_HEADER_OFFSET, 0x100);

            output.write(ncsd);
            output.write(cardInfo);
            writePadding(output, CCI_PARTITION_OFFSET - output.getFilePointer(), (byte) 0xFF);

            input.seek(actualContentOffset);
            long copied = 0;
            while (copied < contentSize) {
                checkCancelled();
                int amount = (int) Math.min(buffer.length, contentSize - copied);
                input.readFully(buffer, 0, amount);
                output.write(buffer, 0, amount);
                copied += amount;
                if (listener != null) listener.onProgress(copied, contentSize);
            }
            writePadding(output, paddedContentSize - contentSize, (byte) 0xFF);
            output.getFD().sync();
            completed = true;
            return new Result(titleId, contentSize);
            }
        } catch (IOException | RuntimeException error) {
            throw error;
        } finally {
            if (createdOutput && !completed && outputFile.exists()) outputFile.delete();
        }
    }

    private static long selectMediaSize(long usedSize) throws IOException {
        long[] supported = {
                128L * 1024 * 1024, 256L * 1024 * 1024, 512L * 1024 * 1024,
                1024L * 1024 * 1024, 2L * 1024 * 1024 * 1024,
                4L * 1024 * 1024 * 1024, 8L * 1024 * 1024 * 1024
        };
        for (long capacity : supported) {
            if (usedSize <= capacity) return capacity;
        }
        throw new IOException("El contenido supera la capacidad máxima admitida para una imagen CCI.");
    }

    private static int tmdHeaderOffset(long signatureType) {
        if (signatureType == 0x00010000L || signatureType == 0x00010003L) return 0x240;
        if (signatureType == 0x00010001L || signatureType == 0x00010004L) return 0x140;
        if (signatureType == 0x00010002L || signatureType == 0x00010005L) return 0x7C;
        return -1;
    }

    private static void checkCancelled() throws IOException {
        if (Thread.currentThread().isInterrupted()) {
            throw new IOException("Conversión cancelada.");
        }
    }

    private static long align(long value, int alignment) throws IOException {
        if (value < 0 || alignment <= 0) throw new IOException("Alineación o tamaño inválido.");
        long remainder = value % alignment;
        return remainder == 0 ? value : checkedAdd(value, alignment - remainder);
    }

    private static long checkedAdd(long a, long b) throws IOException {
        if (a < 0 || b < 0 || a > Long.MAX_VALUE - b) throw new IOException("Desbordamiento en los offsets CIA.");
        return a + b;
    }

    private static long checkedMultiply(long a, long b) throws IOException {
        if (a < 0 || b < 0 || (a != 0 && b > Long.MAX_VALUE / a)) throw new IOException("Desbordamiento en el tamaño NCCH.");
        return a * b;
    }

    private static long readU32(RandomAccessFile file, long offset) throws IOException {
        file.seek(offset);
        return Integer.toUnsignedLong(Integer.reverseBytes(file.readInt()));
    }

    private static long readU64(RandomAccessFile file, long offset) throws IOException {
        file.seek(offset);
        long value = file.readLong();
        return Long.reverseBytes(value);
    }

    private static long readU32BigEndian(RandomAccessFile file, long offset) throws IOException {
        file.seek(offset);
        return Integer.toUnsignedLong(file.readInt());
    }

    private static long readU64BigEndian(RandomAccessFile file, long offset) throws IOException {
        file.seek(offset);
        return file.readLong();
    }

    private static int readU16BigEndian(RandomAccessFile file, long offset) throws IOException {
        file.seek(offset);
        return file.readUnsignedShort();
    }

    private static long u32le(byte[] data, int offset) {
        return Integer.toUnsignedLong((data[offset] & 0xFF)
                | ((data[offset + 1] & 0xFF) << 8)
                | ((data[offset + 2] & 0xFF) << 16)
                | ((data[offset + 3] & 0xFF) << 24));
    }

    private static void putU32le(byte[] data, int offset, long value) {
        data[offset] = (byte) value;
        data[offset + 1] = (byte) (value >>> 8);
        data[offset + 2] = (byte) (value >>> 16);
        data[offset + 3] = (byte) (value >>> 24);
    }

    private static void putU64le(byte[] data, int offset, long value) {
        for (int i = 0; i < 8; i++) data[offset + i] = (byte) (value >>> (i * 8));
    }

    private static byte[] longToBigEndian(long value) {
        byte[] result = new byte[8];
        for (int i = 7; i >= 0; i--) {
            result[i] = (byte) value;
            value >>>= 8;
        }
        return result;
    }

    private static byte[] reverse(byte[] value) {
        byte[] result = value.clone();
        for (int i = 0; i < result.length / 2; i++) {
            byte temp = result[i];
            result[i] = result[result.length - 1 - i];
            result[result.length - 1 - i] = temp;
        }
        return result;
    }

    private static byte[] hashRange(RandomAccessFile input, long offset, long length) throws IOException {
        MessageDigest digest = sha256();
        byte[] buffer = new byte[COPY_BUFFER_SIZE];
        input.seek(offset);
        long remaining = length;
        while (remaining > 0) {
            checkCancelled();
            int amount = (int) Math.min(buffer.length, remaining);
            input.readFully(buffer, 0, amount);
            digest.update(buffer, 0, amount);
            remaining -= amount;
        }
        return digest.digest();
    }

    private static MessageDigest sha256() throws IOException {
        try {
            return MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException e) {
            throw new IOException("SHA-256 no está disponible.", e);
        }
    }

    private static void writePadding(RandomAccessFile output, long count, byte value) throws IOException {
        if (count < 0) throw new IOException("Offset de salida inválido.");
        byte[] padding = new byte[8192];
        Arrays.fill(padding, value);
        while (count > 0) {
            checkCancelled();
            int amount = (int) Math.min(padding.length, count);
            output.write(padding, 0, amount);
            count -= amount;
        }
    }
}
