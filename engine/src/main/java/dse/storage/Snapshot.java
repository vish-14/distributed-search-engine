package dse.storage;

import dse.query.Searcher.Leaf;
import java.util.List;

/**
 * The segments visible at one moment. Each search uses a single snapshot from start to end.
 * It holds one reference to every reader, and passes them on when the last search lets go.
 */
final class Snapshot extends RefCounted {
    final long generation;  // changes with every commit or merge; part of the cache key
    final List<Segment> segments;
    final List<Leaf> leaves;

    Snapshot(long generation, List<Segment> segments) {
        this.generation = generation;
        this.segments = List.copyOf(segments);
        this.leaves = segments.stream().map(Segment::leaf).toList();
        for (Segment segment : segments) {
            if (!segment.reader().tryRetain()) throw new IllegalStateException("segment already closed");
        }
    }

    @Override void free() {
        for (Segment segment : segments) segment.reader().release();
    }
}
