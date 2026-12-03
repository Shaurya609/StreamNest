package app.streamnest;

import static org.junit.Assert.*;
import java.util.HashMap;
import java.util.Map;
import org.junit.Test;

public class RangeDeadlinesTest {
  @Test public void abandonedHeaderDoesNotCompeteWithResumeRange() {
    RangeDeadlines deadlines = new RangeDeadlines();
    Map<Integer, Integer> urgent = new HashMap<>();
    deadlines.update(1, 0, 4, p -> p == 0, urgent::put, urgent::remove);
    deadlines.update(2, 81, 83, p -> false, urgent::put, urgent::remove);
    assertEquals(Integer.valueOf(0), urgent.get(81));
    deadlines.remove(1, p -> false, urgent::put, urgent::remove);
    assertEquals(Map.of(81, 0, 82, 150, 83, 300), urgent);
  }

  @Test public void overlappingReadersKeepTheirSharedPieces() {
    RangeDeadlines deadlines = new RangeDeadlines();
    Map<Integer, Integer> urgent = new HashMap<>();
    deadlines.update(1, 25, 28, p -> false, urgent::put, urgent::remove);
    deadlines.update(2, 27, 30, p -> false, urgent::put, urgent::remove);
    deadlines.remove(2, p -> false, urgent::put, urgent::remove);
    assertEquals(Map.of(25, 0, 26, 150, 27, 300, 28, 450), urgent);
    deadlines.update(1, 26, 28, p -> p == 27, urgent::put, urgent::remove);
    assertEquals(Map.of(26, 0, 28, 300), urgent);
  }
}
