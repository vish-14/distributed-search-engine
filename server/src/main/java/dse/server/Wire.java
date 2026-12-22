package dse.server;

import dse.index.Document;
import dse.query.SearchResult;
import dse.query.SearchResult.Hit;
import dse.score.CollectionStats;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Converts between Java records and the JSON sent over HTTP. */
final class Wire {
    private Wire() {}

    static Map<String, Object> toJson(CollectionStats stats) {
        return Map.of("docCount", stats.docCount(), "totalLength", stats.totalLength(), "docFreqs", stats.docFreqs());
    }

    static CollectionStats collectionStats(Object json) {
        Map<String, Long> docFreqs = new HashMap<>();
        object(field(json, "docFreqs")).forEach((term, df) -> docFreqs.put(term, number(df)));
        return new CollectionStats(number(field(json, "docCount")), number(field(json, "totalLength")), docFreqs);
    }

    static Map<String, Object> toJson(SearchResult result) {
        List<Object> hits = new ArrayList<>();
        for (Hit hit : result.hits()) {
            hits.add(Map.of("id", hit.id(), "title", hit.title(), "snippet", hit.snippet(), "score", hit.score()));
        }
        return Map.of("totalHits", result.totalHits(), "totalIsExact", result.totalIsExact(), "hits", hits);
    }

    static SearchResult searchResult(Object json) {
        List<Hit> hits = new ArrayList<>();
        for (Object hit : list(field(json, "hits"))) {
            hits.add(new Hit(string(field(hit, "id")), string(field(hit, "title")), string(field(hit, "snippet")),
                    ((Number) field(hit, "score")).doubleValue()));
        }
        return new SearchResult(number(field(json, "totalHits")), (Boolean) field(json, "totalIsExact"), hits);
    }

    static Map<String, Object> toJson(Document d) {
        return Map.of("id", d.id(), "title", d.title(), "body", d.body());
    }

    /** Accepts one document or a list of them. */
    static List<Document> documents(Object json) {
        List<Document> out = new ArrayList<>();
        for (Object item : json instanceof List<?> many ? many : List.of(json)) {
            Map<String, Object> d = object(item);
            out.add(new Document(string(field(d, "id")), string(d.getOrDefault("title", "")),
                    string(d.getOrDefault("body", ""))));
        }
        return out;
    }

    static Object field(Object json, String name) {
        Object value = object(json).get(name);
        if (value == null) throw new IllegalArgumentException("missing field: " + name);
        return value;
    }

    @SuppressWarnings("unchecked")  // Json only creates maps with String keys
    static Map<String, Object> object(Object json) {
        if (json instanceof Map<?, ?> map) return (Map<String, Object>) map;
        throw new IllegalArgumentException("expected a JSON object");
    }

    static List<?> list(Object json) {
        if (json instanceof List<?> list) return list;
        throw new IllegalArgumentException("expected a JSON list");
    }

    static String string(Object json) {
        if (json instanceof String s) return s;
        throw new IllegalArgumentException("expected a JSON string");
    }

    static long number(Object json) {
        if (json instanceof Long n) return n;
        throw new IllegalArgumentException("expected a whole number");
    }
}
