package dse.query;

import dse.index.LeafIndex;
import dse.index.Postings;
import dse.score.Similarity.TermScorer;

/** Matches the documents containing one term. */
final class TermIterator implements ScoredIterator {
    private final Postings postings;
    private final TermScorer scorer;
    private final double maxScore;
    private final LeafIndex leaf;

    TermIterator(Postings postings, TermScorer scorer, double maxScore, LeafIndex leaf) {
        this.postings = postings;
        this.scorer = scorer;
        this.maxScore = maxScore;
        this.leaf = leaf;
    }

    int[] positions() {
        return postings.positions();
    }

    @Override public double score() {
        return scorer.score(postings.freq(), leaf.docLength(postings.doc()));
    }

    @Override public double maxScore() {
        return maxScore;
    }

    @Override public int doc() {
        return postings.doc();
    }

    @Override public int next() {
        return postings.next();
    }

    @Override public int advance(int target) {
        return postings.advance(target);
    }

    @Override public long cost() {
        return postings.cost();
    }
}
