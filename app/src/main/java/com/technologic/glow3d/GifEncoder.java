package com.technologic.glow3d;

import java.io.IOException;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;

/**
 * Small animated GIF encoder (Techno Logic - Glow 3D).
 * Each frame gets its own 256-color palette (median cut), then LZW compression.
 */
public final class GifEncoder {

    private final OutputStream out;
    private final int width;
    private final int height;
    private final int delayCs; // delay per frame in 1/100 s
    private boolean started = false;

    public GifEncoder(OutputStream out, int width, int height, int delayMs) {
        this.out = out;
        this.width = width;
        this.height = height;
        this.delayCs = Math.max(2, delayMs / 10);
    }

    /** argb: width*height pixels (0xAARRGGBB). Alpha is ignored (frames are opaque). */
    public void addFrame(int[] argb) throws IOException {
        if (argb.length < width * height) throw new IllegalArgumentException("frame too small");
        if (!started) {
            writeHeader();
            started = true;
        }
        int n = width * height;

        // 1) histogram of 15-bit colors
        int[] hist = new int[32768];
        for (int i = 0; i < n; i++) {
            int c = argb[i];
            int key = ((c >> 9) & 0x7C00) | ((c >> 6) & 0x03E0) | ((c >> 3) & 0x001F);
            hist[key]++;
        }
        // 2) palette by median cut
        int[] palette = medianCut(hist);
        // 3) map present colors to nearest palette entry
        int[] lut = new int[32768];
        int palSize = palette.length;
        for (int key = 0; key < 32768; key++) {
            if (hist[key] == 0) continue;
            int r = ((key >> 10) & 31) * 255 / 31;
            int g = ((key >> 5) & 31) * 255 / 31;
            int b = (key & 31) * 255 / 31;
            int best = 0;
            int bestD = Integer.MAX_VALUE;
            for (int p = 0; p < palSize; p++) {
                int pc = palette[p];
                int dr = ((pc >> 16) & 255) - r;
                int dg = ((pc >> 8) & 255) - g;
                int db = (pc & 255) - b;
                int d = dr * dr * 3 + dg * dg * 4 + db * db * 2;
                if (d < bestD) {
                    bestD = d;
                    best = p;
                    if (d == 0) break;
                }
            }
            lut[key] = best;
        }
        byte[] indices = new byte[n];
        for (int i = 0; i < n; i++) {
            int c = argb[i];
            int key = ((c >> 9) & 0x7C00) | ((c >> 6) & 0x03E0) | ((c >> 3) & 0x001F);
            indices[i] = (byte) lut[key];
        }

        // Graphic Control Extension
        out.write(0x21);
        out.write(0xF9);
        out.write(4);
        out.write(0x04); // disposal: do not dispose
        writeShort(delayCs);
        out.write(0);
        out.write(0);

        // Image Descriptor with local color table (256 entries)
        out.write(0x2C);
        writeShort(0);
        writeShort(0);
        writeShort(width);
        writeShort(height);
        out.write(0x80 | 7);
        for (int p = 0; p < 256; p++) {
            int pc = p < palSize ? palette[p] : 0;
            out.write((pc >> 16) & 255);
            out.write((pc >> 8) & 255);
            out.write(pc & 255);
        }
        // Image data
        out.write(8);
        lzw(indices);
        out.write(0);
    }

    public void finish() throws IOException {
        if (!started) {
            writeHeader();
            started = true;
        }
        out.write(0x3B);
        out.flush();
    }

    private void writeHeader() throws IOException {
        out.write(new byte[]{'G', 'I', 'F', '8', '9', 'a'});
        writeShort(width);
        writeShort(height);
        out.write(0x70); // no global color table, 8 bit color resolution
        out.write(0);
        out.write(0);
        // loop forever
        out.write(0x21);
        out.write(0xFF);
        out.write(11);
        out.write(new byte[]{'N', 'E', 'T', 'S', 'C', 'A', 'P', 'E', '2', '.', '0'});
        out.write(3);
        out.write(1);
        writeShort(0);
        out.write(0);
    }

    private void writeShort(int v) throws IOException {
        out.write(v & 255);
        out.write((v >> 8) & 255);
    }

    // ---------------- median cut ----------------

    private static final class Box {
        int[] keys;
        int[] counts;
        int from, to; // [from, to)
        int rMin, rMax, gMin, gMax, bMin, bMax;

        void computeRange() {
            rMin = gMin = bMin = 31;
            rMax = gMax = bMax = 0;
            for (int i = from; i < to; i++) {
                int k = keys[i];
                int r = (k >> 10) & 31, g = (k >> 5) & 31, b = k & 31;
                if (r < rMin) rMin = r;
                if (r > rMax) rMax = r;
                if (g < gMin) gMin = g;
                if (g > gMax) gMax = g;
                if (b < bMin) bMin = b;
                if (b > bMax) bMax = b;
            }
        }

        int span() {
            return Math.max(rMax - rMin, Math.max(gMax - gMin, bMax - bMin));
        }

        long weight() {
            long s = 0;
            for (int i = from; i < to; i++) s += counts[i];
            return s;
        }
    }

    private static int[] medianCut(int[] hist) {
        int distinct = 0;
        for (int h : hist) if (h > 0) distinct++;
        int[] keys = new int[distinct];
        int[] counts = new int[distinct];
        int j = 0;
        for (int k = 0; k < 32768; k++) {
            if (hist[k] > 0) {
                keys[j] = k;
                counts[j] = hist[k];
                j++;
            }
        }
        if (distinct <= 256) {
            int[] pal = new int[distinct];
            for (int i = 0; i < distinct; i++) pal[i] = keyToRgb(keys[i]);
            return pal;
        }
        List<Box> boxes = new ArrayList<>();
        Box first = new Box();
        first.keys = keys;
        first.counts = counts;
        first.from = 0;
        first.to = distinct;
        first.computeRange();
        boxes.add(first);

        while (boxes.size() < 256) {
            // pick box with largest (span * log weight) that can be split
            Box best = null;
            double bestScore = -1;
            for (Box b : boxes) {
                if (b.to - b.from < 2 || b.span() == 0) continue;
                double score = b.span() * Math.log(1 + b.weight());
                if (score > bestScore) {
                    bestScore = score;
                    best = b;
                }
            }
            if (best == null) break;
            final int axisShift;
            int rs = best.rMax - best.rMin, gs = best.gMax - best.gMin, bs = best.bMax - best.bMin;
            if (gs >= rs && gs >= bs) axisShift = 5;
            else if (rs >= bs) axisShift = 10;
            else axisShift = 0;
            sortRange(keys, counts, best.from, best.to, axisShift);
            long total = best.weight();
            long acc = 0;
            int split = best.from + 1;
            for (int i = best.from; i < best.to - 1; i++) {
                acc += counts[i];
                split = i + 1;
                if (acc * 2 >= total) break;
            }
            Box other = new Box();
            other.keys = keys;
            other.counts = counts;
            other.from = split;
            other.to = best.to;
            best.to = split;
            best.computeRange();
            other.computeRange();
            boxes.add(other);
        }

        int[] pal = new int[boxes.size()];
        for (int i = 0; i < boxes.size(); i++) {
            Box b = boxes.get(i);
            long sr = 0, sg = 0, sb = 0, sw = 0;
            for (int k = b.from; k < b.to; k++) {
                int key = keys[k];
                long c = counts[k];
                sr += c * (((key >> 10) & 31) * 255 / 31);
                sg += c * (((key >> 5) & 31) * 255 / 31);
                sb += c * ((key & 31) * 255 / 31);
                sw += c;
            }
            if (sw == 0) sw = 1;
            pal[i] = (int) ((sr / sw) << 16 | (sg / sw) << 8 | (sb / sw));
        }
        return pal;
    }

    private static int keyToRgb(int key) {
        int r = ((key >> 10) & 31) * 255 / 31;
        int g = ((key >> 5) & 31) * 255 / 31;
        int b = (key & 31) * 255 / 31;
        return (r << 16) | (g << 8) | b;
    }

    /** sort keys/counts in [from,to) by one 5-bit channel (counting sort). */
    private static void sortRange(int[] keys, int[] counts, int from, int to, int shift) {
        int len = to - from;
        int[] bucket = new int[33];
        for (int i = from; i < to; i++) bucket[((keys[i] >> shift) & 31) + 1]++;
        for (int i = 1; i < 33; i++) bucket[i] += bucket[i - 1];
        int[] k2 = new int[len];
        int[] c2 = new int[len];
        for (int i = from; i < to; i++) {
            int v = (keys[i] >> shift) & 31;
            int pos = bucket[v]++;
            k2[pos] = keys[i];
            c2[pos] = counts[i];
        }
        System.arraycopy(k2, 0, keys, from, len);
        System.arraycopy(c2, 0, counts, from, len);
    }

    // ---------------- LZW ----------------

    private final byte[] block = new byte[255];
    private int blockLen;
    private int bitBuf;
    private int bitCount;

    private void lzw(byte[] data) throws IOException {
        final int minCodeSize = 8;
        final int clearCode = 1 << minCodeSize;
        final int eoiCode = clearCode + 1;
        int codeSize = minCodeSize + 1;
        int nextCode = eoiCode + 1;
        HashMap<Integer, Integer> dict = new HashMap<>(8192);

        blockLen = 0;
        bitBuf = 0;
        bitCount = 0;

        emit(clearCode, codeSize);
        if (data.length == 0) {
            emit(eoiCode, codeSize);
            flushBits();
            return;
        }
        int prefix = data[0] & 255;
        for (int i = 1; i < data.length; i++) {
            int k = data[i] & 255;
            int key = (prefix << 8) | k;
            Integer found = dict.get(key);
            if (found != null) {
                prefix = found;
                continue;
            }
            emit(prefix, codeSize);
            if (nextCode < 4096) {
                dict.put(key, nextCode);
                if (nextCode == (1 << codeSize)) codeSize++;
                nextCode++;
            } else {
                emit(clearCode, codeSize);
                dict.clear();
                codeSize = minCodeSize + 1;
                nextCode = eoiCode + 1;
            }
            prefix = k;
        }
        emit(prefix, codeSize);
        emit(eoiCode, codeSize);
        flushBits();
    }

    private void emit(int code, int size) throws IOException {
        bitBuf |= code << bitCount;
        bitCount += size;
        while (bitCount >= 8) {
            addByte(bitBuf & 255);
            bitBuf >>>= 8;
            bitCount -= 8;
        }
    }

    private void flushBits() throws IOException {
        if (bitCount > 0) {
            addByte(bitBuf & 255);
            bitBuf = 0;
            bitCount = 0;
        }
        if (blockLen > 0) {
            out.write(blockLen);
            out.write(block, 0, blockLen);
            blockLen = 0;
        }
    }

    private void addByte(int b) throws IOException {
        block[blockLen++] = (byte) b;
        if (blockLen == 255) {
            out.write(255);
            out.write(block, 0, 255);
            blockLen = 0;
        }
    }
}
