package dse.storage;

import dse.query.Query;
import dse.query.SearchResult;
import dse.score.CollectionStats;
import dse.score.Similarity;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Remembers the results of the most recently used queries.
 *
 * <p>Nothing is ever invalidated. The key holds everything the result depends on, including the
 * index generation, so after a commit old entries can no longer be found and simply age out.
 */
final class QueryCache {
    /** @param stats null when the index uses its own numbers, which follow from the generation */
    record Key(long generation, Query query, int k, Similarity similarity, CollectionStats stats) {}

    private final Map<Key, SearchResult> entries;
    private long hits;
    private long misses;

    QueryCache(int capacity) {
        // Access order: get() moves an entry to the end, so the first one is the least recently used.
        entries = new LinkedHashMap<>(16, 0.75f, true) {
            private static final long serialVersionUID = 1;

            @Override protected boolean removeEldestEntry(Map.Entry<Key, SearchResult> eldest) {
                return size() > capacity;
            }
        };
    }

    synchronized SearchResult get(Key key) {
        SearchResult result = entries.get(key);
        if (result == null) misses++;
        else hits++;
        return result;
    }

    synchronized void put(Key key, SearchResult result) {
        entries.put(key, result);
    }

    synchronized long hits() {
        return hits;
    }

    synchronized long misses() {
        return misses;
    }
}
