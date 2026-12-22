# distributed-search-engine

A small full-text search engine, written from scratch in Java 21. You add documents over HTTP, it builds an inverted index on disk, and it returns the best matches for a query, ranked with BM25. The index can be split over several machines, with a coordinator that queries all of them and combines the results.

The engine and the server use only the JDK, with no Lucene and no database. `engine/` contains the search engine and `server/` adds HTTP and sharding.

On 286,945 Simple English Wikipedia articles, a typical query takes 0.6 ms.

## quick start

```sh
docker compose up --build
```

This starts three shards and a coordinator and loads 24 sample documents. Open http://localhost:8080, or use curl:

```sh
$ curl 'localhost:8080/search?q=index+merge&k=1'
```

If a shard goes down, the others still answer and the response names the missing one. To see it, run `docker compose stop shard2` and search again:

```
{"hits":[{"id":"lsm-tree","title":"LSM tree","score":2.2006915177533077,"snippet":"A log-structured..."}],
 "totalHits":4,"totalIsExact":true,"partial":true,"failedShards":["http://shard2:8080"],"tookMs":593.2}
```

To run a single node without Docker:

```sh
./gradlew :server:installDist
server/build/install/server/bin/server node --data data/node --port 8080
```

## usage

Add documents, search them, delete them:

```sh
curl localhost:8080/documents -d '[{"id": "1", "title": "Hello", "body": "a tiny search engine"}]'
curl 'localhost:8080/search?q=tiny+AND+engine'
curl -X DELETE localhost:8080/documents/1
```

Queries can be words (`fast search`), `AND` / `OR`, `"exact phrases"`, and any mix with parentheses. There is also `GET /stats` and `GET /health`.

## how it works

```mermaid
flowchart LR
    client([client]) --> coordinator
    coordinator --> s1[shard 1]
    coordinator --> s2[shard 2]
    coordinator --> s3[shard 3]
    s1 --- d1[(segments)]
    s2 --- d2[(segments)]
    s3 --- d3[(segments)]
```

**Write.** Text is split into words. Each word gets a list of the documents and positions where it occurs. The lists are built in memory, compressed, and written to disk as an immutable segment. A background thread merges small segments into bigger ones.

**Search.** The coordinator first asks every shard how common the query words are and adds up the answers. It then sends the query with those totals to every shard, so each one scores as if it held the whole index. Every shard returns its best k, and the coordinator merges them.

## components

| | |
|---|---|
| `engine/.../analysis` | splits text into words, the same way for documents and queries |
| `engine/.../index` | in-memory inverted index with positions |
| `engine/.../query` | query parser, AND / OR / phrase matching, top-k heap |
| `engine/.../score` | BM25, and TF-IDF as a baseline |
| `engine/.../storage` | segment files, k-way merge, deletes, crash-safe commits, query cache |
| `server/` | HTTP API, results page, shard coordinator |
| `benchmark/` | Wikipedia import, latency and ranking tests, comparison with Lucene |

## tech stack

- Java 21, with the JDK's own `HttpServer`, `HttpClient` and virtual threads
- Gradle and JUnit 5
- Docker Compose and GitHub Actions
- Lucene 9.12.1, used only in `benchmark/` for comparison

## benchmarks

Search time for the top 10, over 1,200 queries generated from article text:

| | p50 | p99 |
|---|---|---|
| this engine | 0.62 ms | 22.5 ms |
| Lucene | 0.60 ms | 5.7 ms |

Ranking quality on the 300 test queries of BEIR SciFact, nothing tuned:

| | NDCG@10 | Recall@100 |
|---|---|---|
| TF-IDF | 0.6469 | 0.8869 |
| BM25 | 0.6634 | 0.8826 |
| Lucene BM25 | 0.6606 | 0.8826 |
| Lucene BM25 + stemming and stop words | 0.6826 | 0.9282 |

Effect of each optimisation (mean time per query):

| | before | after |
|---|---|---|
| MaxScore, on queries of 2 to 4 words | 5.83 ms | 1.12 ms |
| skip pointers, on a rare word AND "the" | 1.35 ms | 0.28 ms |
| query cache, 67% hit rate | 2.52 ms | 0.75 ms |

Building the index takes 81 s and 201 MB (Lucene: 52 s, 155 MB). All of this ran on one laptop: i5-1240P, 16 GB RAM, Windows 11, 768 MB heap, one query thread, files already in the OS cache. Search times are the median of three rounds; build and cache are single runs.

To reproduce, with Java 21 and Bash:

```sh
mkdir -p data
curl -Lo data/wiki.bz2 https://dumps.wikimedia.org/simplewiki/latest/simplewiki-latest-pages-articles.xml.bz2
curl -Lo data/scifact.zip https://public.ukp.informatik.tu-darmstadt.de/thakur/BEIR/datasets/scifact.zip
unzip data/scifact.zip -d data
./gradlew :benchmark:installJars
java -cp 'benchmark/build/jars/*' dse.bench.Main extract data/wiki.bz2 data/simplewiki.tsv
./benchmark/run.sh
```

## tests

```sh
./gradlew test
```

Random queries are checked against a brute-force scan of every document. A real process is killed in the middle of commits, and every confirmed write has to survive. Three shards have to return exactly the same scores as one index.
