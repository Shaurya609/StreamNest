package app.streamnest;

import java.util.HashMap;
import java.util.Map;
import java.util.function.IntConsumer;
import java.util.function.IntPredicate;

/** Keeps urgent piece deadlines scoped to HTTP readers that still need them. */
final class RangeDeadlines {
  interface SetDeadline {
    void set(int piece, int milliseconds);
  }

  private final Map<Long, int[]> readers = new HashMap<>();
  private Map<Integer, Integer> scheduled = new HashMap<>();

  void update(long reader, int first, int last, IntPredicate available,
      SetDeadline set, IntConsumer reset) {
    readers.put(reader, new int[] {first, last});
    reconcile(available, set, reset);
  }

  void remove(long reader, IntPredicate available, SetDeadline set, IntConsumer reset) {
    if (readers.remove(reader) != null) reconcile(available, set, reset);
  }

  private void reconcile(IntPredicate available, SetDeadline set, IntConsumer reset) {
    Map<Integer, Integer> needed = new HashMap<>();
    for (int[] bounds : readers.values()) {
      for (int piece = bounds[0]; piece <= bounds[1]; piece++) {
        if (!available.test(piece)) needed.merge(piece, (piece - bounds[0]) * 150, Math::min);
      }
    }
    for (int piece : scheduled.keySet()) {
      if (!needed.containsKey(piece)) reset.accept(piece);
    }
    needed.forEach((piece, deadline) -> {
      if (!deadline.equals(scheduled.get(piece))) set.set(piece, deadline);
    });
    scheduled = needed;
  }
}
