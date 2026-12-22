package dse.query;

import static org.junit.jupiter.api.Assertions.assertEquals;

import dse.index.DocIterator;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.TreeSet;
import org.junit.jupiter.api.Test;

class IntersectionTest {
    /** Iterator over a fixed array that counts how often it is moved. */
    private static final class ArrayIterator implements DocIterator {
        private final int[] docs;
        private int index = -1;
        int moves;

        ArrayIterator(int... docs) {
            this.docs = docs;
        }

        @Override public int doc() {
            if (index < 0) return -1;
            return index < docs.length ? docs[index] : NO_MORE_DOCS;
        }

        @Override public int next() {
            moves++;
            if (index < docs.length) index++;
            return doc();
        }

        @Override public int advance(int target) {
            moves++;
            while (doc() < target) index++;
            return doc();
        }

        @Override public long cost() {
            return docs.length;
        }
    }

    private static List<Integer> all(DocIterator it) {
        List<Integer> out = new ArrayList<>();
        while (it.next() != DocIterator.NO_MORE_DOCS) out.add(it.doc());
        return out;
    }

    @Test void findsCommonDocuments() {
        assertEquals(List.of(3, 9), all(new Intersection(List.of(
                new ArrayIterator(1, 3, 5, 9), new ArrayIterator(2, 3, 9, 10), new ArrayIterator(0, 3, 4, 9)))));
    }

    @Test void emptyInputGivesEmptyResult() {
        assertEquals(List.of(), all(new Intersection(List.of(new ArrayIterator(1, 2), new ArrayIterator()))));
    }

    @Test void singleInputPassesThrough() {
        assertEquals(List.of(0, 7), all(new Intersection(List.of(new ArrayIterator(0, 7)))));
    }

    @Test void advanceNeverMovesBackwards() {
        Intersection it = new Intersection(List.of(new ArrayIterator(1, 5, 8), new ArrayIterator(1, 5, 8)));
        assertEquals(5, it.advance(2));
        assertEquals(5, it.advance(5));
        assertEquals(5, it.advance(0));
        assertEquals(8, it.next());
        assertEquals(DocIterator.NO_MORE_DOCS, it.next());
        assertEquals(DocIterator.NO_MORE_DOCS, it.next());
    }

    @Test void workDependsOnTheRarestList() {
        int[] common = new int[10_000];
        for (int i = 0; i < common.length; i++) common[i] = i;
        ArrayIterator commonList = new ArrayIterator(common);
        assertEquals(List.of(10, 9_000), all(new Intersection(List.of(commonList, new ArrayIterator(10, 9_000)))));
        assertEquals(2, commonList.moves);
    }

    @Test void matchesSetIntersectionOnRandomLists() {
        Random random = new Random(1);
        for (int round = 0; round < 500; round++) {
            List<ArrayIterator> inputs = new ArrayList<>();
            TreeSet<Integer> expected = null;
            for (int i = 0; i < 1 + random.nextInt(4); i++) {
                TreeSet<Integer> docs = new TreeSet<>();
                for (int n = random.nextInt(60); n > 0; n--) docs.add(random.nextInt(80));
                inputs.add(new ArrayIterator(docs.stream().mapToInt(Integer::intValue).toArray()));
                if (expected == null) expected = docs;
                else expected.retainAll(docs);
            }
            assertEquals(List.copyOf(expected), all(new Intersection(inputs)));
        }
    }
}
