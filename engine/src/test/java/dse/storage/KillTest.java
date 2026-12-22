package dse.storage;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dse.index.Document;
import dse.query.QueryParser;
import dse.query.SearchResult;
import dse.score.Similarity;
import dse.storage.SearchIndex.Options;
import java.io.BufferedReader;
import java.io.IOException;
import java.nio.file.Path;
import java.util.Random;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Kills a real process that is committing and merging, then checks that every commit it had
 * confirmed is still there. This covers process crashes. It cannot cover power cuts: the
 * operating system survives here and still writes out its cache.
 */
class KillTest {
    private static final int IDS = 10;

    /** Child process: writes version 0, 1, 2, ... of ten documents and prints each after commit. */
    public static final class Writer {
        public static void main(String[] args) throws IOException {
            SearchIndex index = SearchIndex.open(Path.of(args[0]), new Options(Long.MAX_VALUE, 2, true, 0));
            for (int version = Integer.parseInt(args[1]); ; version++) {
                index.add(new Document("d" + version % IDS, "", "x " + version));
                index.commit();
                System.out.println(version);
            }
        }
    }

    @Test void confirmedCommitsSurviveAKilledProcess(@TempDir Path dir) throws Exception {
        Random random = new Random();
        int confirmed = -1;
        for (int round = 0; round < 6; round++) {
            Process process = new ProcessBuilder(Path.of(System.getProperty("java.home"), "bin", "java").toString(),
                    "-Xmx64m", "-cp", System.getProperty("java.class.path"), Writer.class.getName(),
                    dir.toString(), String.valueOf(confirmed + 1)).redirectError(ProcessBuilder.Redirect.INHERIT).start();
            try (BufferedReader out = process.inputReader()) {
                int target = confirmed + 20 + random.nextInt(60);
                String line = "";
                while (confirmed < target && (line = out.readLine()) != null) confirmed = Integer.parseInt(line);
                assertTrue(line != null, "writer stopped by itself");
                Thread.sleep(random.nextInt(10));  // land at different points inside a commit
                process.destroyForcibly().waitFor();
                while ((line = out.readLine()) != null) confirmed = Integer.parseInt(line);
            }

            try (SearchIndex index = SearchIndex.open(dir, new Options(Long.MAX_VALUE, 2, false, 0))) {
                SearchResult result = index.search(QueryParser.parse("x"), 100, Similarity.BM25);
                assertEquals(IDS, result.totalHits());
                int newest = -1;
                for (SearchResult.Hit hit : result.hits()) {
                    int version = Integer.parseInt(hit.snippet().substring(2));
                    assertTrue(version > confirmed - IDS, "lost a confirmed write: " + hit + " after " + confirmed);
                    newest = Math.max(newest, version);
                }
                // The commit running when the process died may or may not have made it. Both are fine.
                assertTrue(newest == confirmed || newest == confirmed + 1, newest + " vs " + confirmed);
                confirmed = newest;
            }
        }
    }
}
