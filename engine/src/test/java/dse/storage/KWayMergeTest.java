package dse.storage;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.Iterator;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.Random;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;

class KWayMergeTest {
    private static <T> List<T> all(Iterator<T> it) {
        List<T> out = new ArrayList<>();
        it.forEachRemaining(out::add);
        return out;
    }

    @Test void mergesSortedInputs() {
        assertEquals(List.of("a", "b", "c", "d", "e"), all(new KWayMerge<>(List.of(
                List.of("b", "e").iterator(), List.<String>of().iterator(), List.of("a", "c", "d").iterator()),
                Comparator.<String>naturalOrder())));
    }

    @Test void equalItemsKeepTheOrderOfTheirInputs() {
        record Item(String key, int source) {}
        assertEquals(List.of(new Item("x", 0), new Item("x", 1), new Item("x", 2)), all(new KWayMerge<>(List.of(
                List.of(new Item("x", 0)).iterator(), List.of(new Item("x", 1)).iterator(),
                List.of(new Item("x", 2)).iterator()), Comparator.comparing(Item::key))));
    }

    @Test void noInputs() {
        KWayMerge<String> merge = new KWayMerge<>(List.of(), Comparator.naturalOrder());
        assertFalse(merge.hasNext());
        assertThrows(NoSuchElementException.class, merge::next);
    }

    @Test void readsOnlyOneItemAheadOfEachInput() {
        int[] read = {0};
        Iterator<Integer> counting = IntStream.range(0, 1000).peek(i -> read[0]++).iterator();
        KWayMerge<Integer> merge = new KWayMerge<>(List.of(counting), Comparator.naturalOrder());
        for (int i = 0; i < 10; i++) merge.next();
        assertEquals(11, read[0]);
    }

    @Test void matchesSortingOnRandomInputs() {
        Random random = new Random(5);
        for (int round = 0; round < 200; round++) {
            List<Iterator<Integer>> inputs = new ArrayList<>();
            List<Integer> expected = new ArrayList<>();
            for (int i = random.nextInt(8); i > 0; i--) {
                List<Integer> run = random.ints(random.nextInt(30), 0, 50).sorted().boxed().toList();
                inputs.add(run.iterator());
                expected.addAll(run);
            }
            expected.sort(null);
            assertEquals(expected, all(new KWayMerge<>(inputs, Comparator.naturalOrder())));
        }
    }
}
