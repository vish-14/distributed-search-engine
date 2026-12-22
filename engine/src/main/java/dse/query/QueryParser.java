package dse.query;

import dse.analysis.Analyzer;
import java.util.ArrayList;
import java.util.List;

/**
 * Recursive-descent parser, one method per grammar rule:
 * <pre>
 *   or      := and ( ["OR"] and )*        words side by side mean OR
 *   and     := primary ( "AND" primary )*
 *   primary := "(" or ")" | '"' text '"' | word
 * </pre>
 * AND binds tighter than OR. The operators are upper case, so "and" is still a normal word.
 */
public final class QueryParser {
    /** Also bounds the recursion depth. */
    public static final int MAX_LENGTH = 1000;

    private final Analyzer analyzer = new Analyzer();
    private List<String> tokens;
    private int next;

    private QueryParser() {}

    /** @throws IllegalArgumentException if the query is malformed */
    public static Query parse(String text) {
        if (text.length() > MAX_LENGTH) {
            throw new IllegalArgumentException("query is longer than " + MAX_LENGTH + " characters");
        }
        QueryParser parser = new QueryParser();
        parser.tokens = tokenize(text);
        Query query = parser.or();
        if (parser.peek() != null) throw new IllegalArgumentException("unexpected " + parser.peek());
        return query;
    }

    /** Splits into "(", ")", words, and phrases. A phrase token keeps its opening quote as a marker. */
    private static List<String> tokenize(String text) {
        List<String> out = new ArrayList<>();
        int i = 0;
        while (i < text.length()) {
            char c = text.charAt(i);
            if (Character.isWhitespace(c)) {
                i++;
            } else if (c == '(' || c == ')') {
                out.add(String.valueOf(c));
                i++;
            } else if (c == '"') {
                int end = text.indexOf('"', i + 1);
                if (end < 0) throw new IllegalArgumentException("missing closing quote");
                out.add(text.substring(i, end));
                i = end + 1;
            } else {
                int start = i;
                while (i < text.length() && !Character.isWhitespace(text.charAt(i))
                        && "()\"".indexOf(text.charAt(i)) < 0) i++;
                out.add(text.substring(start, i));
            }
        }
        return out;
    }

    private String peek() {
        return next < tokens.size() ? tokens.get(next) : null;
    }

    private Query or() {
        List<Query> children = new ArrayList<>();
        addIfPresent(children, and());
        while (peek() != null && !peek().equals(")")) {
            if (peek().equals("OR")) next++;
            addIfPresent(children, and());
        }
        return children.size() == 1 ? children.get(0) : new Query.Or(List.copyOf(children));
    }

    private Query and() {
        List<Query> children = new ArrayList<>();
        addIfPresent(children, primary());
        while ("AND".equals(peek())) {
            next++;
            addIfPresent(children, primary());
        }
        if (children.isEmpty()) return null;
        return children.size() == 1 ? children.get(0) : new Query.And(List.copyOf(children));
    }

    /** Null when the text has no indexable characters, e.g. "&amp;". Such words are ignored. */
    private Query primary() {
        String token = peek();
        if (token == null) throw new IllegalArgumentException("the query is empty or ends too early");
        next++;
        if (token.equals("(")) {
            Query inner = or();
            if (!")".equals(peek())) throw new IllegalArgumentException("missing closing parenthesis");
            next++;
            return inner;
        }
        if (token.equals(")") || token.equals("AND") || token.equals("OR")) {
            throw new IllegalArgumentException("unexpected " + token);
        }
        // A word such as "e-mail" gives two terms, which must be adjacent: treat it as a phrase.
        List<String> terms = analyzer.analyze(token);
        if (terms.isEmpty()) return null;
        return terms.size() == 1 ? new Query.Term(terms.get(0)) : new Query.Phrase(List.copyOf(terms));
    }

    private static void addIfPresent(List<Query> children, Query child) {
        if (child != null) children.add(child);
    }
}
