package dse.score;

/** A ranking formula. */
public enum Similarity {
    /** Baseline: (1 + ln tf) * ln(1 + N/df) / sqrt(document length). */
    TF_IDF {
        @Override public TermScorer scorer(long df, CollectionStats stats) {
            double idf = Math.log(1 + (double) stats.docCount() / df);
            return (tf, length) -> (1 + Math.log(tf)) * idf / Math.sqrt(length);
        }

        /** Grows with tf without limit, so there is no useful bound and nothing is skipped. */
        @Override public double maxScore(long df, CollectionStats stats) {
            return Double.POSITIVE_INFINITY;
        }
    },

    /** BM25: extra occurrences count less and less, and long documents are penalised. */
    BM25 {
        @Override public TermScorer scorer(long df, CollectionStats stats) {
            double idf = idf(df, stats);
            double averageLength = stats.averageLength();
            return (tf, length) ->
                    idf * tf * (K1 + 1) / (tf + K1 * (1 - B + B * length / averageLength));
        }

        /** tf / (tf + something positive) is below 1, whatever the document looks like. */
        @Override public double maxScore(long df, CollectionStats stats) {
            return idf(df, stats) * (K1 + 1);
        }

        private double idf(long df, CollectionStats stats) {
            return Math.log(1 + (stats.docCount() - df + 0.5) / (df + 0.5));
        }
    };

    static final double K1 = 1.2;
    static final double B = 0.75;

    /** Scorer for one term. {@code df} is the number of documents containing it. */
    public abstract TermScorer scorer(long df, CollectionStats stats);

    /** Upper bound of what the scorer can return for this term. */
    public abstract double maxScore(long df, CollectionStats stats);

    @FunctionalInterface
    public interface TermScorer {
        double score(int termFrequency, int documentLength);
    }
}
