package dse.query;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import dse.query.TopK.Entry;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Random;
import org.junit.jupiter.api.Test;

class TopKTest {
    @Test void keepsTheBestInOrder() {
        TopK top = new TopK(2);
        top.offer(1, 0.5);
        top.offer(2, 3.0);
        top.offer(3, 1.0);
        assertEquals(List.of(new Entry(2, 3.0), new Entry(3, 1.0)), top.drain());
    }

    @Test void returnsFewerWhenThereAreFewer() {
        TopK top = new TopK(10);
        assertEquals(List.of(), top.drain());
        top.offer(4, 1.0);
        assertEquals(List.of(new Entry(4, 1.0)), top.drain());
    }

    @Test void tiesGoToTheSmallerDocument() {
        TopK top = new TopK(2);
        for (int doc : new int[] {5, 1, 9, 3}) top.offer(doc, 1.0);
        assertEquals(List.of(new Entry(1, 1.0), new Entry(3, 1.0)), top.drain());
    }

    @Test void rejectsZero() {
        assertThrows(IllegalArgumentException.class, () -> new TopK(0));
    }

    @Test void matchesFullSortOnRandomInput() {
        Random random = new Random(2);
        for (int round = 0; round < 300; round++) {
            int k = 1 + random.nextInt(20);
            TopK top = new TopK(k);
            List<Entry> all = new ArrayList<>();
            for (int doc = 0; doc < random.nextInt(200); doc++) {
                double score = random.nextInt(30) / 10.0;  // few values, so there are many ties
                top.offer(doc, score);
                all.add(new Entry(doc, score));
            }
            all.sort(Comparator.comparingDouble(Entry::score).reversed().thenComparingInt(Entry::doc));
            assertEquals(all.subList(0, Math.min(k, all.size())), top.drain());
        }
    }
}
