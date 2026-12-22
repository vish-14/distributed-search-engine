package dse.score;

/** A ranking formula. */
public enum Similarity {
    /** Baseline: (1 + ln tf) * ln(1 + N/df) / sqrt(document length). */
    TF_IDF {
        @Override public TermScorer scorer(long df, CollectionStats stats) {
            double idf = Math.log(1 + (double) stats.docCount() / df);
            return (tf, length) -> (1 + Math.log(tf)) * idf / Math.sqrt(length);
        }
    },

    /** BM25: extra occurrences count less and less, and long documents are penalised. */
    BM25 {
        @Override public TermScorer scorer(long df, CollectionStats stats) {
            double idf = Math.log(1 + (stats.docCount() - df + 0.5) / (df + 0.5));
            double averageLength = stats.averageLength();
            return (tf, length) ->
                    idf * tf * (K1 + 1) / (tf + K1 * (1 - B + B * length / averageLength));
        }
    };

    static final double K1 = 1.2;
    static final double B = 0.75;

    /** Scorer for one term. {@code df} is the number of documents containing it. */
    public abstract TermScorer scorer(long df, CollectionStats stats);

    @FunctionalInterface
    public interface TermScorer {
        double score(int termFrequency, int documentLength);
    }
}
