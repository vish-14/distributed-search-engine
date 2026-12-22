package dse.server;

import dse.query.SearchResult.Hit;
import java.util.Locale;

/** The results page: one form and a list, no scripts. All document text must go through escape(). */
final class ResultsPage {
    private ResultsPage() {}

    static String html(String query, String results) {
        return """
                <!doctype html>
                <html lang="en"><head><meta charset="utf-8"><title>Search</title>
                <style>body{font:16px/1.5 sans-serif;max-width:44em;margin:2em auto;padding:0 1em}
                input{font:inherit;width:70%%}li{margin-bottom:1em}small{color:#555}</style></head>
                <body><form action="/"><input name="q" aria-label="Search" value="%s" autofocus>
                <button>Search</button></form>
                %s</body></html>
                """.formatted(escape(query), results);
    }

    static String results(Backend.SearchResponse response, double tookMs) {
        StringBuilder out = new StringBuilder();
        if (!response.failedShards().isEmpty()) {
            out.append(message("Partial results: " + response.failedShards().size() + " shard(s) did not answer."));
        }
        out.append(String.format(Locale.ROOT, "<p><small>%s%d matches in %.1f ms</small></p>\n<ol>\n",
                response.result().totalIsExact() ? "" : "at least ", response.result().totalHits(), tookMs));
        for (Hit hit : response.result().hits()) {
            String title = hit.title().isEmpty() ? hit.id() : hit.title();
            out.append(String.format(Locale.ROOT, "<li><b>%s</b> <small>%.3f</small><br>%s</li>\n",
                    escape(title), hit.score(), escape(hit.snippet())));
        }
        return out.append("</ol>\n").toString();
    }

    static String message(String text) {
        return "<p role=\"alert\">" + escape(text) + "</p>\n";
    }

    static String escape(String s) {
        return s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;");
    }
}
