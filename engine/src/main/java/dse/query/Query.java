package dse.query;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/** Parsed query. Records give value equality, which the query cache relies on. */
public sealed interface Query {
    record Term(String term) implements Query {}

    record Phrase(List<String> terms) implements Query {}

    record And(List<Query> children) implements Query {}

    record Or(List<Query> children) implements Query {}

    /** Every distinct term in the query: the ones whose document frequency is needed. */
    default Set<String> distinctTerms() {
        Set<String> out = new LinkedHashSet<>();
        collect(this, out);
        return out;
    }

    private static void collect(Query query, Set<String> out) {
        switch (query) {
            case Term t -> out.add(t.term());
            case Phrase p -> out.addAll(p.terms());
            case And a -> a.children().forEach(child -> collect(child, out));
            case Or o -> o.children().forEach(child -> collect(child, out));
        }
    }

    /** Bag-of-words query: matches documents with at least one of the terms. */
    static Query anyOf(List<String> terms) {
        return new Or(terms.stream().map(t -> (Query) new Term(t)).toList());
    }
}
