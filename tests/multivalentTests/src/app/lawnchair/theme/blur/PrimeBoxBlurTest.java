package app.lawnchair.theme.blur;

import static org.junit.Assert.assertArrayEquals;

import org.junit.Test;
import java.util.Random;

public class PrimeBoxBlurTest {
    @Test
    public void uniformColorIsUnchangedEvenAtEdges() {
        int[] input = {0xff123456, 0xff123456, 0xff123456, 0xff123456};
        int[] result = new int[input.length];
        PrimeBoxBlur.pass(input, result, 2, 2, 10, true);
        assertArrayEquals(input, result);
        PrimeBoxBlur.pass(input, result, 2, 2, 10, false);
        assertArrayEquals(input, result);
    }

    @Test
    public void slidingWindowMatchesReferenceForBothAxes() {
        Random random = new Random(11);
        for (int width = 1; width <= 7; width++) {
            for (int height = 1; height <= 5; height++) {
                int[] input = new int[width * height];
                for (int i = 0; i < input.length; i++) input[i] = random.nextInt();
                for (int radius : new int[]{1, 3, 10}) {
                    for (boolean horizontal : new boolean[]{true, false}) {
                        int[] actual = new int[input.length];
                        PrimeBoxBlur.pass(input, actual, width, height, radius, horizontal);
                        assertArrayEquals(reference(input, width, height, radius, horizontal), actual);
                    }
                }
            }
        }
    }

    private int[] reference(int[] input, int width, int height, int radius, boolean horizontal) {
        int[] result = new int[input.length];
        for (int y = 0; y < height; y++) {
            for (int x = 0; x < width; x++) {
                int pixel = 0;
                for (int shift = 0; shift <= 24; shift += 8) {
                    int sum = 0;
                    for (int offset = -radius; offset <= radius; offset++) {
                        int sx = Math.max(0, Math.min(width - 1, horizontal ? x + offset : x));
                        int sy = Math.max(0, Math.min(height - 1, horizontal ? y : y + offset));
                        sum += (input[sy * width + sx] >>> shift) & 255;
                    }
                    pixel |= (sum / (radius * 2 + 1)) << shift;
                }
                result[y * width + x] = pixel;
            }
        }
        return result;
    }
}
