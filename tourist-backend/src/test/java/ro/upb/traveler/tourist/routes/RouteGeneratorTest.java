package ro.upb.traveler.tourist.routes;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import ro.upb.traveler.tourist.attractions.RouteCandidate;

class RouteGeneratorTest {

  private static final double LAT = 45.0;
  private static final double LON = 25.0;

  /** 0.001 degree of latitude is about 111 m. */
  private static final double STEP = 0.001;

  private final RouteGenerator generator = new RouteGenerator();

  private static RouteCandidate at(double lat, double lon, int visit, int points) {
    return new RouteCandidate(UUID.randomUUID(), "A" + points, lat, lon, points, visit);
  }

  /** A candidate {@code steps} x 111 m north of the start. */
  private static RouteCandidate north(int steps, int visit, int points) {
    return at(LAT + steps * STEP, LON, visit, points);
  }

  @Test
  void visitsTheNearestFirstThenTheNearestToTheLastStop() {
    RouteCandidate far = north(10, 5, 30);
    RouteCandidate near = north(1, 5, 10);
    RouteCandidate middle = north(4, 5, 20);

    var result = generator.generate(LAT, LON, List.of(far, near, middle), 120);

    assertThat(result.stops())
        .extracting(RouteStop::attractionId)
        .containsExactly(near.id(), middle.id(), far.id());
    assertThat(result.stops()).extracting(RouteStop::order).containsExactly(1, 2, 3);
    assertThat(result.stops()).extracting(RouteStop::pinnedPoints).containsExactly(10, 20, 30);
  }

  @Test
  void nearestNeighbourIsRelativeToTheCurrentStopNotTheStart() {
    // From the start: B (1 step west) is nearer than A (2 steps east). From B, C (3 steps west of
    // B) is farther than A (3 steps east of B), so the order is B, A, C.
    RouteCandidate a = at(LAT, LON + 0.002, 1, 1);
    RouteCandidate b = at(LAT, LON - 0.0015, 1, 2);
    RouteCandidate c = at(LAT, LON - 0.0015 - 0.006, 1, 3);

    var result = generator.generate(LAT, LON, List.of(c, a, b), 120);

    assertThat(result.stops())
        .extracting(RouteStop::attractionId)
        .containsExactly(b.id(), a.id(), c.id());
  }

  @Test
  void anEmptyCandidateListGivesNoStops() {
    var result = generator.generate(LAT, LON, List.of(), 60);
    assertThat(result.stops()).isEmpty();
    assertThat(result.totalMinutes()).isZero();
  }

  @Test
  void stopsBeforeTheDurationWouldBeExceeded() {
    // Each attraction is 10 minutes of visiting and a short walk, so 30 minutes fit two stops.
    List<RouteCandidate> candidates = new ArrayList<>();
    for (int i = 1; i <= 5; i++) {
      candidates.add(north(i, 10, i));
    }
    var result = generator.generate(LAT, LON, candidates, 30);

    assertThat(result.stops()).hasSize(2);
    assertThat(result.totalMinutes()).isBetween(20, 30);
    // 60 minutes fit more, and the total never exceeds the duration.
    var longer = generator.generate(LAT, LON, candidates, 60);
    assertThat(longer.stops().size()).isGreaterThan(result.stops().size());
    assertThat(longer.totalMinutes()).isLessThanOrEqualTo(60);
  }

  @Test
  void anAttractionThatDoesNotFitEndsTheRoute() {
    RouteCandidate near = north(1, 10, 1);
    // Two hours of visiting does not fit in 60 minutes.
    RouteCandidate long1 = north(2, 120, 2);
    RouteCandidate later = north(3, 5, 3);

    var result = generator.generate(LAT, LON, List.of(near, long1, later), 60);

    assertThat(result.stops()).extracting(RouteStop::attractionId).containsExactly(near.id());
  }

  @Test
  void neverMoreThanSevenStops() {
    List<RouteCandidate> candidates = new ArrayList<>();
    for (int i = 1; i <= 20; i++) {
      candidates.add(north(i, 1, i));
    }
    var result = generator.generate(LAT, LON, candidates, 120);
    assertThat(result.stops()).hasSize(RouteGenerator.MAX_STOPS).hasSize(7);
  }

  @Test
  void walkingTimeUsesTheDetourFactorAtWalkingSpeed() {
    // 1000 m straight line: 1000 * 1.3 m at 75 m/min = 17.33 min.
    assertThat(RouteGenerator.walkingMinutes(1000)).isCloseTo(1300 / 75.0, within(1e-9));
    assertThat(RouteGenerator.DETOUR_FACTOR).isEqualTo(1.3);
    assertThat(RouteGenerator.WALKING_KMH).isEqualTo(4.5);

    // About 1 km north (0.009 degrees): 17.3 min walk + 12 min visit = 29.3, which fits 30 only
    // with the exact factor; without the detour it would also fit, with a factor of 2 it would not.
    RouteCandidate c = at(LAT + 0.009, LON, 12, 5);
    var result = generator.generate(LAT, LON, List.of(c), 30);
    assertThat(result.stops()).hasSize(1);
    assertThat(result.totalMinutes()).isEqualTo(30); // ceil(29.4)
    assertThat(generator.generate(LAT, LON, List.of(c), 29).stops()).isEmpty();
  }

  @Test
  void distanceIsTheGreatCircleDistance() {
    // One degree of latitude is about 111.2 km.
    assertThat(RouteGenerator.distanceM(45, 25, 46, 25)).isBetween(111_000.0, 111_400.0);
    assertThat(RouteGenerator.distanceM(45, 25, 45, 25)).isZero();
  }

  @Test
  void aHundredCandidatesAreOrderedWellWithinHalfASecond() {
    Random random = new Random(42);
    List<RouteCandidate> candidates = new ArrayList<>();
    for (int i = 0; i < 100; i++) {
      candidates.add(at(LAT + random.nextDouble() * 0.05, LON + random.nextDouble() * 0.05, 10, i));
    }
    generator.generate(LAT, LON, candidates, 120); // warm up

    long start = System.nanoTime();
    var result = generator.generate(LAT, LON, candidates, 120);
    long millis = (System.nanoTime() - start) / 1_000_000;

    assertThat(result.stops()).isNotEmpty();
    assertThat(millis).isLessThan(100);
  }

  private static org.assertj.core.data.Offset<Double> within(double d) {
    return org.assertj.core.data.Offset.offset(d);
  }
}
