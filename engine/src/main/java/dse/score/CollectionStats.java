package dse.score;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Everything scoring needs to know about the whole collection. Shards add theirs together, so
 * every shard scores with the same numbers a single index would use.
 */
public record CollectionStats(long docCount, long totalLength, Map<String, Long> docFreqs) {
    public CollectionStats {
        docFreqs = Map.copyOf(docFreqs);
    }

    public double averageLength() {
        return docCount == 0 ? 0 : (double) totalLength / docCount;
    }

    public long docFreq(String term) {
        return docFreqs.getOrDefault(term, 0L);
    }

    public static CollectionStats sum(List<CollectionStats> parts) {
        long docs = 0;
        long length = 0;
        Map<String, Long> docFreqs = new HashMap<>();
        for (CollectionStats part : parts) {
            docs += part.docCount;
            length += part.totalLength;
            part.docFreqs.forEach((term, df) -> docFreqs.merge(term, df, Long::sum));
        }
        return new CollectionStats(docs, length, docFreqs);
    }
}
