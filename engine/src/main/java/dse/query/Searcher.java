package dse.query;

import dse.index.DocIterator;
import dse.index.LeafIndex;
import dse.index.Postings;
import dse.index.StoredDoc;
import dse.score.CollectionStats;
import dse.score.Similarity;
import java.util.ArrayList;
import java.util.BitSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Runs a query over one or more leaves and keeps the k best documents. */
public final class Searcher {
    /** A leaf and its deleted documents. The bit set must not change once it is in a Leaf. */
    public record Leaf(LeafIndex index, BitSet deleted) {}

    /** Only for measuring what MaxScore is worth: -Ddse.exhaustive=true scores every match. */
    private static final boolean EXHAUSTIVE = Boolean.getBoolean("dse.exhaustive");

    private Searcher() {}

    /** Collection numbers for these terms. Deleted documents count until a merge removes them. */
    public static CollectionStats stats(List<Leaf> leaves, Set<String> terms) {
        long docs = 0;
        long length = 0;
        for (Leaf leaf : leaves) {
            docs += leaf.index().docCount();
            length += leaf.index().totalLength();
        }
        Map<String, Long> docFreqs = new HashMap<>();
        for (String term : terms) {
            long df = 0;
            for (Leaf leaf : leaves) df += leaf.index().docFreq(term);
            docFreqs.put(term, df);
        }
        return new CollectionStats(docs, length, docFreqs);
    }

    public static SearchResult search(List<Leaf> leaves, Query query, int k,
                                      Similarity similarity, CollectionStats stats) {
        TopK top = new TopK(k);
        long matches = 0;
        boolean exact = true;
        int base = 0;  // leaf documents are numbered from 0, so shift them to be unique
        for (Leaf leaf : leaves) {
            ScoredIterator it = rootIterator(query, leaf.index(), similarity, stats);
            if (it != null) {
                MaxScoreIterator pruning = it instanceof MaxScoreIterator m ? m : null;
                if (pruning != null) pruning.setMinScore(top.minScore());
                for (int doc = it.next(); doc != DocIterator.NO_MORE_DOCS; doc = it.next()) {
                    if (leaf.deleted().get(doc)) continue;
                    matches++;
                    top.offer(base + doc, it.score());
                    if (pruning != null) pruning.setMinScore(top.minScore());
                }
                if (pruning != null) exact &= pruning.visitedAllMatches();
            }
            base += leaf.index().docCount();
        }
        List<SearchResult.Hit> hits = new ArrayList<>();
        for (TopK.Entry entry : top.drain()) {
            StoredDoc d = storedDoc(leaves, entry.doc());
            hits.add(new SearchResult.Hit(d.id(), d.title(), d.snippet(), entry.score()));
        }
        return new SearchResult(matches, exact, hits);
    }

    private static StoredDoc storedDoc(List<Leaf> leaves, int doc) {
        for (Leaf leaf : leaves) {
            if (doc < leaf.index().docCount()) return leaf.index().storedDoc(doc);
            doc -= leaf.index().docCount();
        }
        throw new IllegalStateException("document number out of range");
    }

    /** An OR at the top of the query can skip documents; everything else runs in full. */
    private static ScoredIterator rootIterator(Query query, LeafIndex leaf, Similarity similarity,
                                               CollectionStats stats) {
        if (query instanceof Query.Or or && !EXHAUSTIVE) {
            List<ScoredIterator> children = children(or.children(), leaf, similarity, stats);
            return children.isEmpty() ? null : new MaxScoreIterator(children);
        }
        return iterator(query, leaf, similarity, stats);
    }

    /** Builds the iterator tree for one leaf, or returns null if nothing in it can match. */
    private static ScoredIterator iterator(Query query, LeafIndex leaf, Similarity similarity,
                                           CollectionStats stats) {
        return switch (query) {
            case Query.Term t -> term(t.term(), leaf, similarity, stats);
            case Query.Phrase p -> {
                List<TermIterator> terms = new ArrayList<>();
                for (String term : p.terms()) {
                    TermIterator it = term(term, leaf, similarity, stats);
                    if (it == null) yield null;
                    terms.add(it);
                }
                yield new PhraseIterator(terms);
            }
            case Query.And a -> {
                List<ScoredIterator> children = children(a.children(), leaf, similarity, stats);
                yield children.size() < a.children().size() ? null : new AndIterator(children);
            }
            case Query.Or o -> {
                List<ScoredIterator> children = children(o.children(), leaf, similarity, stats);
                yield children.isEmpty() ? null : new OrIterator(children);
            }
        };
    }

    private static List<ScoredIterator> children(List<Query> queries, LeafIndex leaf,
                                                 Similarity similarity, CollectionStats stats) {
        List<ScoredIterator> out = new ArrayList<>();
        for (Query query : queries) {
            ScoredIterator it = iterator(query, leaf, similarity, stats);
            if (it != null) out.add(it);
        }
        return out;
    }

    private static TermIterator term(String term, LeafIndex leaf, Similarity similarity,
                                     CollectionStats stats) {
        Postings postings = leaf.postings(term);
        if (postings == null) return null;
        // A shard may gain a term after the shared numbers were collected; never divide by zero.
        long df = Math.max(1, stats.docFreq(term));
        return new TermIterator(postings, similarity.scorer(df, stats), similarity.maxScore(df, stats), leaf);
    }
}
