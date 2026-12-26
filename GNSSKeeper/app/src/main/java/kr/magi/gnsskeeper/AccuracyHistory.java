package kr.magi.gnsskeeper;

/** v0.4 화면 그래프용 최근 정확도(메모리만). 기록 스레드가 쓰고 화면 스레드가 읽으므로 전부 synchronized. */
final class AccuracyHistory {
    static final int CAPACITY = 300;
    static final long SPACING_NANOS = 1_000_000_000L, WINDOW_NANOS = CAPACITY * SPACING_NANOS;
    private final long[] time = new long[CAPACITY];
    private final float[] value = new float[CAPACITY];
    private int head, size;

    synchronized void clear() { head = size = 0; }

    /** 같은 1초 안의 값은 마지막 것으로 바꿔 5분치를 유지한다. */
    synchronized void add(long nanos, float accuracy) {
        if (Float.isNaN(accuracy) || accuracy < 0) return;
        if (size > 0) {
            int last = (head + size - 1) % CAPACITY;
            if (nanos - time[last] < SPACING_NANOS) { value[last] = accuracy; return; }
        }
        int at = (head + size) % CAPACITY;
        if (size == CAPACITY) head = (head + 1) % CAPACITY; else size++;
        time[at] = nanos; value[at] = accuracy;
    }

    /** {나이(초), 정확도} 쌍. 오래된 것부터, 5분 안의 값만. */
    synchronized float[][] recent(long now) {
        int skip = 0;
        while (skip < size && now - time[(head + skip) % CAPACITY] > WINDOW_NANOS) skip++;
        float[][] out = new float[size - skip][2];
        for (int i = skip; i < size; i++) {
            int k = (head + i) % CAPACITY;
            out[i - skip][0] = Math.max(0, now - time[k]) / 1e9f; out[i - skip][1] = value[k];
        }
        return out;
    }
}
