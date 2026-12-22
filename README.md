# Distributed search engine

A full-text search engine written from scratch in Java 21. You add documents over HTTP and search
them by words, phrases, `AND` and `OR`. Results are ranked with BM25. The index lives on disk, can
be changed while searches run, and can be split over several machines.

The engine and server use only the JDK: no Lucene, no Elasticsearch, no database. Lucene appears
only in the benchmarks, as something to compare with.

```mermaid
flowchart LR
    client([Client]) -->|HTTP| coordinator[Coordinator]
    coordinator -->|1. word statistics<br>2. query| shard1[Shard 1]
    coordinator --> shard2[Shard 2]
    coordinator --> shard3[Shard 3]
    subgraph each [Inside each shard]
        direction TB
        buffer[Memory buffer] -->|commit| segments[(Segments on disk)]
        segments -->|background merge| segments
        manifest[Manifest] -.lists.-> segments
    end
    shard2 --- each
```

## Run it

With Docker (three shards, a coordinator and 24 sample documents):

```
docker compose up --build
```

Open <http://localhost:8080>. If that port is taken, set the `PORT` environment variable. To see
partial results, stop a shard with `docker compose stop shard2` and search again.

Without Docker, as a single node:

```
./gradlew :server:installDist
server/build/install/server/bin/server node --data data/node --port 8080
```

## API

| Request | What it does |
|---|---|
| `GET /search?q=...&k=10` | The k best matches |
| `POST /documents` | Adds or replaces one document or a list: `{"id": "1", "title": "...", "body": "..."}` |
| `DELETE /documents/{id}` | Deletes a document |
| `GET /stats`, `GET /health` | Index numbers; `ok`, `degraded` or `down` |
| `GET /` | Results page |

Query syntax: `fast search` (any word), `fast AND search`, `"search engine"`,
`(fast OR quick) AND "search engine"`.

```
$ curl 'localhost:8080/search?q=index+merge&k=1'     # with shard 2 stopped
{"hits":[{"id":"lsm-tree","title":"LSM tree","score":2.2006915177533077,"snippet":"A log-structured..."}],
 "totalHits":4,"totalIsExact":true,"partial":true,"failedShards":["http://shard2:8080"],"tookMs":593.2}
```

When documents are added or deleted, the reply comes after the change is on disk and searchable.
Send documents in batches: each request is one commit.

## Components

| Component | Job | Code |
|---|---|---|
| Analyzer | Splits text into lower-case words, the same way for documents and queries | `engine/.../analysis` |
| Memory index | Maps each word to the documents and positions where it occurs | `engine/.../index` |
| Query engine | Parses a query, intersects or unites document lists, checks phrases, keeps the best k in a heap | `engine/.../query` |
| Scoring | BM25, and TF-IDF as a baseline | `engine/.../score` |
| Storage | Compressed segment files, k-way merge, deletes, crash-safe manifest, query cache | `engine/.../storage` |
| Server | HTTP API, JSON, results page | `server/` |
| Coordinator | Sends a query to all shards, merges their answers, handles timeouts | `server/.../Coordinator.java` |
| Benchmarks | Wikipedia import, latency, ranking quality, Lucene comparison | `benchmark/` |

[docs/DESIGN.md](docs/DESIGN.md) explains the file format, the commit steps and the trade-offs.

## Tech stack

| | |
|---|---|
| Language | Java 21 |
| HTTP | JDK `HttpServer` and `HttpClient`, virtual threads |
| Build and tests | Gradle, JUnit 5 |
| Demo and CI | Docker Compose, GitHub Actions |
| Benchmarks only | Lucene 9.12.1, Apache Commons Compress |

## Results

Measured on 22 December 2026 on one laptop: Intel i5-1240P, 16 GB RAM, NVMe SSD, Windows 11,
Temurin 21.0.13, 768 MB heap, one query thread. Data: 286,945 articles from the Simple English
Wikipedia dump of 1 December 2026, 328 MB of plain text.

**Build**, with a 64 MB memory limit, merged into one segment at the end (one run):

| | Time | Index size |
|---|---|---|
| This engine | 80.8 s | 200.8 MB |
| Lucene | 52.3 s | 154.5 MB |

**Search time** for the 10 best results, 1,200 queries, 5 times each. Each cell is the median of
three rounds.

| Queries | This engine p50 | This engine p99 | Lucene p50 | Lucene p99 |
|---|---|---|---|---|
| All | 0.62 ms | 22.5 ms | 0.60 ms | 5.7 ms |
| 2 to 4 words (OR) | 0.73 ms | 9.2 ms | 0.69 ms | 4.7 ms |
| Article titles (OR) | 0.28 ms | 2.3 ms | 0.46 ms | 2.2 ms |
| Two words (AND) | 0.69 ms | 12.4 ms | 0.64 ms | 5.7 ms |
| Three-word phrases | 1.43 ms | 47.0 ms | 0.57 ms | 11.9 ms |

Typical queries take about as long as in Lucene. The slowest 1% take about four times as long,
mostly phrases made of very common words.

**What the optimisations bring:**

| Change | Queries | Before (mean) | After (mean) |
|---|---|---|---|
| MaxScore: skip documents that cannot reach the top 10 | 2 to 4 words (OR) | 5.83 ms | 1.12 ms |
| Skip pointers | Rare word AND "the" | 1.35 ms | 0.28 ms |
| Skip pointers | Two random words (AND) | 1.93 ms | 1.78 ms |
| Query cache, 200 entries | 20,000 requests, 67% repeats in cache | 2.52 ms | 0.75 ms |

MaxScore was the answer to a profile that showed most time going into scoring matches of common
words. The cache was measured in one run. With it, p50 falls from 0.73 to 0.001 ms and p99 from
50 to 15 ms.

**Ranking quality** on the 300 test queries of BEIR SciFact, with no tuning:

| Engine | NDCG@10 | Recall@100 |
|---|---|---|
| This engine, TF-IDF | 0.6469 | 0.8869 |
| This engine, BM25 | 0.6634 | 0.8826 |
| Lucene BM25, same kind of analyzer | 0.6606 | 0.8826 |
| Lucene BM25, with stemming and stop words | 0.6826 | 0.9282 |

**How far to trust this.** The 1,200 queries are generated from article text because there is no
public query log for this data. The repeated requests in the cache test follow a Zipf distribution
I chose. Files were already in the operating system's cache. Single runs differed by 30% or more,
which is why the search times are medians.

<details><summary>Repeat the measurements</summary>

```
mkdir data
curl -Lo data/wiki.bz2 https://dumps.wikimedia.org/simplewiki/latest/simplewiki-latest-pages-articles.xml.bz2
curl -Lo data/scifact.zip https://public.ukp.informatik.tu-darmstadt.de/thakur/BEIR/datasets/scifact.zip
unzip data/scifact.zip -d data
./gradlew :benchmark:installJars
java -cp 'benchmark/build/jars/*' dse.bench.Main extract data/wiki.bz2 data/simplewiki.tsv
./benchmark/run.sh
```

This needs Java 21 and Bash. Extracting takes about 5 minutes and the benchmarks about 20.
</details>

## Tests

```
./gradlew test
```

- Random queries on random documents are compared with a scan that reads every document.
- A real process is killed during commits and merges. Every confirmed write must still be there.
- Searches run while the same documents are replaced and merged, and must never see a mixture.
- Three shards must return exactly the scores of one index.
- A stopped shard and a hanging shard must both give partial results.

## Known limits

- Each shard has one copy. If it is down, its documents are missing from results and cannot be changed.
- While a shard's machine is unreachable, every search waits for it, up to half of the time limit
  (0.5 s by default). There is no memory of which shards are down.
- Changing the number of shards means indexing everything again.
- No stemming: a search for "index" does not find "indexing".
- No login or encryption. Do not expose it to the internet.
- Only process crashes are tested, not power cuts. On Windows, Java cannot force a directory to disk.
- Segment files have no checksums; only the manifest does.
- The original text is not kept, only the title and the first 200 characters.
- If a query has several words, `totalHits` can be a lower bound. `totalIsExact` says which it is.
