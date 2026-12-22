package dse.bench;

import dse.analysis.Analyzer;
import dse.index.Document;
import dse.score.CollectionStats;
import dse.storage.SearchIndex;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.Set;
import java.util.TreeSet;

/**
 * Makes 1,200 benchmark queries from random articles, always the same ones for the same corpus.
 * There is no public log of real queries for this corpus, so these only imitate a workload.
 * Each line is "kind TAB query".
 */
final class QuerySet {
    private static final int SIZE = 1200;

    private QuerySet() {}

    static void generate(Path corpus, Path target) throws IOException {
        Random random = new Random(42);
        Analyzer analyzer = new Analyzer();
        // Reservoir sampling: a uniform sample of articles in one pass, without loading them all.
        List<Document> sample = new ArrayList<>();
        int[] seen = {0};
        Corpus.forEach(corpus, d -> {
            if (d.body().length() < 200) return;
            seen[0]++;
            if (sample.size() < SIZE) sample.add(d);
            else {
                int slot = random.nextInt(seen[0]);
                if (slot < SIZE) sample.set(slot, d);
            }
        });
        List<String> lines = new ArrayList<>();
        for (int i = 0; i < sample.size(); i++) {
            List<String> words = analyzer.analyze(sample.get(i).body());
            switch (i % 12) {
                case 0, 1, 2 -> lines.add("title\t" + String.join(" ", analyzer.analyze(sample.get(i).title())));
                case 3, 4, 5, 6, 7 -> lines.add("words\t" + String.join(" ", pick(words, 2 + random.nextInt(3), random)));
                case 8, 9 -> lines.add("and\t" + String.join(" AND ", pick(words, 2, random)));
                default -> {
                    int start = random.nextInt(words.size() - 2);
                    lines.add("phrase\t\"" + String.join(" ", words.subList(start, start + 3)) + "\"");
                }
            }
        }
        lines.removeIf(line -> line.endsWith("\t"));  // titles without letters or digits
        Files.write(target, lines);
        System.out.println(lines.size() + " queries written to " + target);
    }

    /** The case skip pointers are made for: a word in at most 100 documents AND the word "the". */
    static void rareAndCommon(SearchIndex index, Path queries, Path target) throws IOException {
        Set<String> words = new TreeSet<>();
        for (String line : Files.readAllLines(queries)) {
            if (line.startsWith("words\t")) words.addAll(List.of(line.substring("words\t".length()).split(" ")));
        }
        CollectionStats stats = index.collectionStats(words);
        List<String> lines = words.stream().filter(w -> stats.docFreq(w) <= 100)
                .map(w -> "rare AND the\t" + w + " AND the").toList();
        Files.write(target, lines);
        System.out.println(lines.size() + " queries written to " + target);
    }

    private static List<String> pick(List<String> words, int count, Random random) {
        List<String> out = new ArrayList<>();
        for (int i = 0; i < count; i++) out.add(words.get(random.nextInt(words.size())));
        return out;
    }
}
