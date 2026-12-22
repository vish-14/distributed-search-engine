package dse.query;

import dse.index.DocIterator;

/** A query node while it runs: it walks the matching documents and can score the current one. */
interface ScoredIterator extends DocIterator {
    double score();

    /** No document can score higher than this. */
    double maxScore();
}
