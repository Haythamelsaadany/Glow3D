package com.technologic.glow3d;

import java.io.ByteArrayOutputStream;
import java.util.ArrayList;
import java.util.List;

/**
 * Builds an animated WebP from single-frame WebP files
 * (for example the output of Bitmap.compress(WEBP_LOSSY)).
 * Used for WhatsApp animated stickers.
 */
public final class AnimatedWebp {

    private static final class Chunk {
        final String fourcc;
        final byte[] data;

        Chunk(String f, byte[] d) {
            fourcc = f;
            data = d;
        }
    }

    /**
     * @param frames     single-image WebP files, all with the same width/height
     * @param width      canvas width
     * @param height     canvas height
     * @param durationMs duration of each frame
     */
    public static byte[] build(List<byte[]> frames, int width, int height, int durationMs) {
        ByteArrayOutputStream body = new ByteArrayOutputStream();
        writeAscii(body, "WEBP");

        // VP8X: alpha + animation
        byte[] vp8x = new byte[10];
        vp8x[0] = (byte) (0x10 | 0x02);
        put24(vp8x, 4, width - 1);
        put24(vp8x, 7, height - 1);
        writeChunk(body, "VP8X", vp8x);

        // ANIM: transparent background, loop forever
        byte[] anim = new byte[6];
        writeChunk(body, "ANIM", anim);

        for (byte[] frame : frames) {
            List<Chunk> chunks = parse(frame);
            ByteArrayOutputStream fd = new ByteArrayOutputStream();
            byte[] hdr = new byte[16];
            put24(hdr, 0, 0);
            put24(hdr, 3, 0);
            put24(hdr, 6, width - 1);
            put24(hdr, 9, height - 1);
            put24(hdr, 12, Math.max(8, durationMs));
            hdr[15] = 0x03; // do not blend + dispose to background
            fd.write(hdr, 0, hdr.length);
            for (Chunk c : chunks) {
                if (c.fourcc.equals("ALPH") || c.fourcc.equals("VP8 ") || c.fourcc.equals("VP8L")) {
                    writeChunk(fd, c.fourcc, c.data);
                }
            }
            writeChunk(body, "ANMF", fd.toByteArray());
        }

        byte[] b = body.toByteArray();
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        writeAscii(out, "RIFF");
        writeLE32(out, b.length);
        out.write(b, 0, b.length);
        return out.toByteArray();
    }

    private static List<Chunk> parse(byte[] file) {
        List<Chunk> list = new ArrayList<>();
        if (file.length < 12 || file[0] != 'R' || file[1] != 'I' || file[2] != 'F' || file[3] != 'F'
                || file[8] != 'W' || file[9] != 'E' || file[10] != 'B' || file[11] != 'P') {
            throw new IllegalArgumentException("not a WebP file");
        }
        int pos = 12;
        while (pos + 8 <= file.length) {
            String f = new String(file, pos, 4, java.nio.charset.StandardCharsets.US_ASCII);
            int size = (file[pos + 4] & 255) | (file[pos + 5] & 255) << 8
                    | (file[pos + 6] & 255) << 16 | (file[pos + 7] & 255) << 24;
            int start = pos + 8;
            if (size < 0 || start + size > file.length) break;
            byte[] d = new byte[size];
            System.arraycopy(file, start, d, 0, size);
            list.add(new Chunk(f, d));
            pos = start + size + (size & 1);
        }
        return list;
    }

    private static void writeChunk(ByteArrayOutputStream out, String fourcc, byte[] data) {
        writeAscii(out, fourcc);
        writeLE32(out, data.length);
        out.write(data, 0, data.length);
        if ((data.length & 1) == 1) out.write(0);
    }

    private static void writeAscii(ByteArrayOutputStream out, String s) {
        for (int i = 0; i < s.length(); i++) out.write(s.charAt(i));
    }

    private static void writeLE32(ByteArrayOutputStream out, int v) {
        out.write(v & 255);
        out.write((v >> 8) & 255);
        out.write((v >> 16) & 255);
        out.write((v >> 24) & 255);
    }

    private static void put24(byte[] a, int off, int v) {
        a[off] = (byte) (v & 255);
        a[off + 1] = (byte) ((v >> 8) & 255);
        a[off + 2] = (byte) ((v >> 16) & 255);
    }
}
