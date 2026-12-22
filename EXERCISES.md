# Exercises

This branch is `main` with the three core algorithms removed. Write them yourself, then compare
with `git diff exercises main -- engine/src/main`.

| Write this | File | Test |
|---|---|---|
| AND: leapfrog intersection | `query/Intersection.java` | `./gradlew :engine:test --tests '*IntersectionTest'` |
| Top-k min-heap | `query/TopK.java` | `./gradlew :engine:test --tests '*TopKTest'` |
| K-way merge | `storage/KWayMerge.java` | `./gradlew :engine:test --tests '*KWayMergeTest'` |

When all three pass, run `./gradlew test`: search, merging and crash tests build on them.
