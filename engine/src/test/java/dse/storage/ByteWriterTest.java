package dse.storage;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.Random;
import org.junit.jupiter.api.Test;

class ByteWriterTest {
    @Test void varintSizes() {
        long[][] valueAndSize = {{0, 1}, {127, 1}, {128, 2}, {16_383, 2}, {16_384, 3}, {Integer.MAX_VALUE, 5}, {Long.MAX_VALUE, 9}};
        for (long[] expected : valueAndSize) {
            ByteWriter out = new ByteWriter();
            out.writeVarint(expected[0]);
            assertEquals(expected[1], out.size());
            assertEquals(expected[0], new ByteReader(out.array()).readVarlong());
        }
    }

    @Test void readsBackWhatWasWritten() {
        Random random = new Random(4);
        ByteWriter out = new ByteWriter();
        long[] values = random.longs(5_000, 0, Long.MAX_VALUE).map(v -> v >>> random.nextInt(63)).toArray();
        for (long value : values) {
            out.writeVarint(value);
            out.writeString("é" + value);
        }
        ByteReader in = new ByteReader(out.array());
        for (long value : values) {
            assertEquals(value, in.readVarlong());
            assertEquals("é" + value, in.readString());
        }
    }
}
