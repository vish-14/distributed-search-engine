package dse.index;

import java.nio.charset.StandardCharsets;

/** What a caller indexes. {@code id} is the caller's key: adding the same id again replaces it. */
public record Document(String id, String title, String body) {
    public static final int MAX_ID_LENGTH = 512;

    public Document {
        if (id == null || id.isBlank()) throw new IllegalArgumentException("document id is required");
        if (id.length() > MAX_ID_LENGTH) throw new IllegalArgumentException("document id is too long");
        // Ids are stored as UTF-8. A lone surrogate would come back as '?', i.e. as another id.
        if (!StandardCharsets.UTF_8.newEncoder().canEncode(id)) {
            throw new IllegalArgumentException("document id is not valid Unicode");
        }
        if (title == null) title = "";
        if (body == null) body = "";
    }
}
