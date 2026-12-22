package dse.bench;

import java.util.regex.Pattern;

/**
 * Strips wiki markup well enough for indexing. It is not a full parser: templates and tables are
 * dropped whole, so facts that appear only in infoboxes are lost.
 */
final class WikiText {
    private static final Pattern COMMENT = Pattern.compile("<!--.*?-->", Pattern.DOTALL);
    private static final Pattern REFERENCE =
            Pattern.compile("<ref[^>]*/>|<ref.*?</ref>", Pattern.DOTALL | Pattern.CASE_INSENSITIVE);
    private static final Pattern TAG = Pattern.compile("<[^>]*>");
    private static final Pattern FILE_OR_CATEGORY =
            Pattern.compile("\\[\\[(?:File|Image|Category):[^\\[\\]]*]]", Pattern.CASE_INSENSITIVE);
    private static final Pattern LINK = Pattern.compile("\\[\\[(?:[^|\\[\\]]*\\|)?([^\\[\\]]*)]]");
    private static final Pattern EXTERNAL_LINK = Pattern.compile("\\[https?://\\S+\\s*([^]]*)]");
    private static final Pattern MARKUP = Pattern.compile("'{2,}|={2,}|__[A-Z]+__|&nbsp;");
    private static final Pattern SPACES = Pattern.compile("\\s+");

    private WikiText() {}

    static String strip(String text) {
        String s = COMMENT.matcher(text).replaceAll(" ");
        s = REFERENCE.matcher(s).replaceAll(" ");
        s = removeNested(s, "{{", "}}");
        s = removeNested(s, "{|", "|}");
        s = LINK.matcher(FILE_OR_CATEGORY.matcher(s).replaceAll(" ")).replaceAll("$1");
        // Image captions can contain links, so those files only match once the links are gone.
        s = FILE_OR_CATEGORY.matcher(s).replaceAll(" ");
        s = EXTERNAL_LINK.matcher(s).replaceAll("$1");
        s = TAG.matcher(s).replaceAll(" ");
        s = MARKUP.matcher(s).replaceAll(" ");
        return SPACES.matcher(s).replaceAll(" ").strip();
    }

    /** Regular expressions cannot match nested pairs, so count the depth. */
    private static String removeNested(String s, String open, String close) {
        StringBuilder out = new StringBuilder(s.length());
        int depth = 0;
        for (int i = 0; i < s.length(); ) {
            if (s.startsWith(open, i)) {
                depth++;
                i += open.length();
            } else if (depth > 0 && s.startsWith(close, i)) {
                depth--;
                i += close.length();
            } else {
                if (depth == 0) out.append(s.charAt(i));
                i++;
            }
        }
        return out.toString();
    }
}
