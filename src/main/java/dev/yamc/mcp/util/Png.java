package dev.yamc.mcp.util;

import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.zip.CRC32;
import java.util.zip.DeflaterOutputStream;

/** Writes PNG images from ARGB pixels, without AWT (which must not start inside the game on macOS). Uses no Minecraft classes. */
public final class Png {
    private Png() {}

    /** @param argb pixels row by row, each 0xAARRGGBB */
    public static byte[] encode(int width, int height, int[] argb) {
        if (argb.length != width * height) throw new IllegalArgumentException("pixel count");
        try {
            ByteArrayOutputStream raw = new ByteArrayOutputStream();
            try (DeflaterOutputStream z = new DeflaterOutputStream(raw)) {
                byte[] row = new byte[1 + width * 4]; // filter type 0, then RGBA
                for (int y = 0; y < height; y++) {
                    for (int x = 0; x < width; x++) {
                        int p = argb[y * width + x], i = 1 + x * 4;
                        row[i] = (byte) (p >> 16);
                        row[i + 1] = (byte) (p >> 8);
                        row[i + 2] = (byte) p;
                        row[i + 3] = (byte) (p >>> 24);
                    }
                    z.write(row);
                }
            }
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            out.write(new byte[]{(byte) 0x89, 'P', 'N', 'G', '\r', '\n', 0x1a, '\n'});
            ByteArrayOutputStream header = new ByteArrayOutputStream();
            DataOutputStream h = new DataOutputStream(header);
            h.writeInt(width);
            h.writeInt(height);
            h.write(new byte[]{8, 6, 0, 0, 0}); // 8 bits, RGBA, deflate, no filter choice, not interlaced
            chunk(out, "IHDR", header.toByteArray());
            chunk(out, "IDAT", raw.toByteArray());
            chunk(out, "IEND", new byte[0]);
            return out.toByteArray();
        } catch (IOException e) {
            throw new UncheckedIOException(e); // in memory
        }
    }

    private static void chunk(ByteArrayOutputStream out, String type, byte[] data) throws IOException {
        DataOutputStream d = new DataOutputStream(out);
        byte[] t = type.getBytes(StandardCharsets.US_ASCII);
        d.writeInt(data.length);
        d.write(t);
        d.write(data);
        CRC32 crc = new CRC32();
        crc.update(t);
        crc.update(data);
        d.writeInt((int) crc.getValue());
    }

    /** Each pixel made a square of factor × factor. */
    public static int[] scale(int width, int height, int[] argb, int factor) {
        int w = width * factor;
        int[] out = new int[w * height * factor];
        for (int y = 0; y < height * factor; y++)
            for (int x = 0; x < w; x++) out[y * w + x] = argb[(y / factor) * width + x / factor];
        return out;
    }
}
