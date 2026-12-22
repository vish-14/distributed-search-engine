package dse.index;

/** The part of a document kept for display. The full body is not stored. */
public record StoredDoc(String id, String title, String snippet) {
    static final int SNIPPET_LENGTH = 200;

    static StoredDoc of(Document d) {
        String body = d.body().strip();
        int end = Math.min(body.length(), SNIPPET_LENGTH);
        if (end < body.length() && Character.isHighSurrogate(body.charAt(end - 1))) end--;
        return new StoredDoc(d.id(), d.title(), body.substring(0, end));
    }
}
