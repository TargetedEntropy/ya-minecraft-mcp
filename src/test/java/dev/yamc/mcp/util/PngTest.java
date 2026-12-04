package dev.yamc.mcp.util;

import org.junit.jupiter.api.Test;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;

import static org.junit.jupiter.api.Assertions.assertEquals;

class PngTest {
    @Test
    void aDecoderReadsBackTheSamePixels() throws Exception {
        int[] pixels = {0xFFFF0000, 0x8000FF00, 0x00000000, 0xFF0000FF, 0xFF123456, 0xFFFFFFFF};
        BufferedImage img = ImageIO.read(new ByteArrayInputStream(Png.encode(3, 2, pixels)));
        assertEquals(3, img.getWidth());
        assertEquals(2, img.getHeight());
        for (int i = 0; i < pixels.length; i++) assertEquals(pixels[i], img.getRGB(i % 3, i / 3), "pixel " + i);
    }

    @Test
    void scalingRepeatsEachPixel() {
        assertEquals(java.util.List.of(1, 1, 2, 2, 1, 1, 2, 2), java.util.Arrays.stream(Png.scale(2, 1, new int[]{1, 2}, 2)).boxed().toList());
    }
}
