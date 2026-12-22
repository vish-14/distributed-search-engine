package dse.storage;

import java.util.concurrent.atomic.AtomicInteger;

/**
 * Something that is freed when its last user is done, so a merge can retire a segment while
 * searches are still reading it. Starts with one reference, held by the creator.
 */
abstract class RefCounted {
    private final AtomicInteger references = new AtomicInteger(1);

    /** False if it was already freed. The caller must then get a newer one. */
    final boolean tryRetain() {
        while (true) {
            int count = references.get();
            if (count == 0) return false;
            if (references.compareAndSet(count, count + 1)) return true;
        }
    }

    final void release() {
        int count = references.decrementAndGet();
        if (count == 0) free();
        if (count < 0) throw new IllegalStateException("released too often");
    }

    abstract void free();
}
