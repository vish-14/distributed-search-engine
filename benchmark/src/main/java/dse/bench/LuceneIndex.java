package dse.bench;

import dse.query.Query;
import dse.query.SearchResult;
import java.io.Closeable;
import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import org.apache.lucene.analysis.Analyzer;
import org.apache.lucene.document.Document;
import org.apache.lucene.document.Field;
import org.apache.lucene.document.StoredField;
import org.apache.lucene.document.StringField;
import org.apache.lucene.document.TextField;
import org.apache.lucene.index.DirectoryReader;
import org.apache.lucene.index.IndexWriter;
import org.apache.lucene.index.IndexWriterConfig;
import org.apache.lucene.index.Term;
import org.apache.lucene.search.BooleanClause;
import org.apache.lucene.search.BooleanQuery;
import org.apache.lucene.search.IndexSearcher;
import org.apache.lucene.search.PhraseQuery;
import org.apache.lucene.search.ScoreDoc;
import org.apache.lucene.search.TermQuery;
import org.apache.lucene.search.TotalHits;
import org.apache.lucene.search.similarities.BM25Similarity;
import org.apache.lucene.store.FSDirectory;

/** Lucene set up to do the same job: one text field with positions, same stored fields, same BM25. */
final class LuceneIndex implements Closeable {
    private static final String TEXT = "text";
    private static final BM25Similarity BM25 = new BM25Similarity(1.2f, 0.75f);

    private final DirectoryReader reader;
    private final IndexSearcher searcher;

    LuceneIndex(Path directory) throws IOException {
        reader = DirectoryReader.open(FSDirectory.open(directory));
        searcher = new IndexSearcher(reader);
        searcher.setSimilarity(BM25);
        searcher.setQueryCache(null);
    }

    static IndexWriter writer(Path directory, Analyzer analyzer, double bufferMb) throws IOException {
        IndexWriterConfig config = new IndexWriterConfig(analyzer);
        config.setSimilarity(BM25);
        config.setRAMBufferSizeMB(bufferMb);
        config.setOpenMode(IndexWriterConfig.OpenMode.CREATE);
        return new IndexWriter(FSDirectory.open(directory), config);
    }

    static Document convert(dse.index.Document d) {
        Document out = new Document();
        out.add(new StringField("id", d.id(), Field.Store.YES));
        out.add(new StoredField("title", d.title()));
        out.add(new StoredField("snippet", d.body().substring(0, Math.min(200, d.body().length()))));
        out.add(new TextField(TEXT, d.title() + " \n " + d.body(), Field.Store.NO));
        return out;
    }

    /** Runs our own parsed query, so both engines get exactly the same terms and structure. */
    SearchResult search(Query query, int k) throws IOException {
        return search(convert(query), k);
    }

    SearchResult search(org.apache.lucene.search.Query query, int k) throws IOException {
        var top = searcher.search(query, k);
        List<SearchResult.Hit> hits = new ArrayList<>();
        for (ScoreDoc scoreDoc : top.scoreDocs) {
            Document d = searcher.storedFields().document(scoreDoc.doc);
            hits.add(new SearchResult.Hit(d.get("id"), d.get("title"), d.get("snippet"), scoreDoc.score));
        }
        return new SearchResult(top.totalHits.value, top.totalHits.relation == TotalHits.Relation.EQUAL_TO, hits);
    }

    private static org.apache.lucene.search.Query convert(Query query) {
        return switch (query) {
            case Query.Term t -> new TermQuery(new Term(TEXT, t.term()));
            case Query.Phrase p -> new PhraseQuery(TEXT, p.terms().toArray(String[]::new));
            case Query.And a -> combine(a.children(), BooleanClause.Occur.MUST);
            case Query.Or o -> combine(o.children(), BooleanClause.Occur.SHOULD);
        };
    }

    private static org.apache.lucene.search.Query combine(List<Query> children, BooleanClause.Occur occur) {
        BooleanQuery.Builder out = new BooleanQuery.Builder();
        for (Query child : children) out.add(convert(child), occur);
        return out.build();
    }

    @Override public void close() throws IOException {
        reader.close();
    }
}
