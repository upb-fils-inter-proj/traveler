package ro.upb.traveler.tourist.location;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.validation.Validation;
import jakarta.validation.Validator;
import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;

/** Validation and the one-row-per-minute rule, with a fake clock and a fake Redis. */
class LocationServiceTest {

  private static final Instant START = Instant.parse("2026-06-01T10:00:00Z");
  private static final Validator VALIDATOR =
      Validation.buildDefaultValidatorFactory().getValidator();

  private final UUID user = UUID.randomUUID();
  private final MutableClock clock = new MutableClock(START);
  private final Map<String, String> store = new HashMap<>();
  private StringRedisTemplate redis;
  private ValueOperations<String, String> ops;
  private LocationRepository repository;
  private LocationService service;

  @SuppressWarnings("unchecked")
  @BeforeEach
  void setUp() {
    redis = mock(StringRedisTemplate.class);
    ops = mock(ValueOperations.class);
    repository = mock(LocationRepository.class);
    when(redis.opsForValue()).thenReturn(ops);
    when(ops.get(anyString())).thenAnswer(i -> store.get(i.<String>getArgument(0)));
    org.mockito.Mockito.doAnswer(
            i -> {
              store.put(i.getArgument(0), i.getArgument(1));
              return null;
            })
        .when(ops)
        .set(anyString(), anyString(), any(Duration.class));
    when(ops.increment(anyString()))
        .thenAnswer(i -> {
          String key = i.getArgument(0);
          long next = Long.parseLong(store.getOrDefault(key, "0")) + 1;
          store.put(key, Long.toString(next));
          return next;
        });
    when(repository.newestRecordedAt(any())).thenReturn(Optional.empty());
    service = new LocationService(redis, repository, new ObjectMapper(), clock);
  }

  private static LocationDto fix(Instant at) {
    return new LocationDto(44.43, 26.1, 12f, at);
  }

  private static int violations(Double lat, Double lon, Float accuracy) {
    return VALIDATOR.validate(new LocationDto(lat, lon, accuracy, null)).size();
  }

  @Test
  void latitudeLongitudeAndAccuracyAreChecked() {
    assertThat(violations(44.4, 26.1, 10f)).isZero();
    assertThat(violations(90.0, 180.0, 10000f)).isZero();
    assertThat(violations(-90.0, -180.0, 0.1f)).isZero();
    assertThat(violations(90.1, 26.1, 10f)).isEqualTo(1);
    assertThat(violations(-90.1, 26.1, 10f)).isEqualTo(1);
    assertThat(violations(44.4, 180.1, 10f)).isEqualTo(1);
    assertThat(violations(44.4, -180.1, 10f)).isEqualTo(1);
    assertThat(violations(44.4, 26.1, 0f)).isEqualTo(1);
    assertThat(violations(44.4, 26.1, -5f)).isEqualTo(1);
    assertThat(violations(44.4, 26.1, 10000.1f)).isEqualTo(1);
    assertThat(violations(null, null, null)).isEqualTo(3);
  }

  @Test
  void aWeakAccuracyIsStillStored() {
    service.reportLocation(user, new LocationDto(44.43, 26.1, 900f, null));

    verify(repository).save(eq(user), any());
  }

  @Test
  void recordedAtDefaultsToTheServerTime() {
    service.reportLocation(user, new LocationDto(44.43, 26.1, 5f, null));

    assertThat(service.latestPosition(user)).map(LatestPosition::recordedAt).contains(START);
  }

  @Test
  void recordedAtMoreThanTwoMinutesInTheFutureIsRejected() {
    assertThatThrownBy(() -> service.reportLocation(user, fix(START.plusSeconds(121))))
        .isInstanceOf(InvalidLocationException.class);
    service.reportLocation(user, fix(START.plusSeconds(120)));
  }

  @Test
  void recordedAtMoreThanTenMinutesOldIsRejected() {
    assertThatThrownBy(() -> service.reportLocation(user, fix(START.minusSeconds(601))))
        .isInstanceOf(InvalidLocationException.class);
    service.reportLocation(user, fix(START.minusSeconds(600)));
    verify(repository).save(eq(user), any());
  }

  @Test
  void aRejectedFixStoresNothing() {
    assertThatThrownBy(() -> service.reportLocation(user, fix(START.minusSeconds(3600))))
        .isInstanceOf(InvalidLocationException.class);

    verify(repository, never()).save(any(), any());
    assertThat(store).isEmpty();
  }

  @Test
  void theFirstFixIsKeptInHistoryAndTheLatestPositionIsInRedis() {
    service.reportLocation(user, fix(START));

    ArgumentCaptor<LatestPosition> saved = ArgumentCaptor.forClass(LatestPosition.class);
    verify(repository).save(eq(user), saved.capture());
    assertThat(saved.getValue().lat()).isEqualTo(44.43);
    verify(ops).set(eq("pos:" + user), anyString(), eq(Duration.ofMinutes(10)));
    assertThat(service.latestPosition(user)).contains(new LatestPosition(44.43, 26.1, 12f, START));
  }

  @Test
  void aSecondFixWithinAMinuteIsNotKeptInHistory() {
    service.reportLocation(user, fix(START));
    clock.advance(Duration.ofSeconds(59));
    service.reportLocation(user, fix(clock.instant()));

    verify(repository, org.mockito.Mockito.times(1)).save(eq(user), any());
  }

  @Test
  void aFixAMinuteLaterIsKeptInHistory() {
    service.reportLocation(user, fix(START));
    clock.advance(Duration.ofSeconds(61));
    service.reportLocation(user, fix(clock.instant()));

    verify(repository, org.mockito.Mockito.times(2)).save(eq(user), any());
  }

  @Test
  void aMissingMarkerFallsBackToTheDatabase() {
    when(repository.newestRecordedAt(user)).thenReturn(Optional.of(START.minusSeconds(30)));

    service.reportLocation(user, fix(START));

    verify(repository, never()).save(any(), any());
  }

  @Test
  void aMissingMarkerAndAnOldRowInTheDatabaseStoresAFix() {
    when(repository.newestRecordedAt(user)).thenReturn(Optional.of(START.minusSeconds(90)));

    service.reportLocation(user, fix(START));

    verify(repository).save(eq(user), any());
  }

  @Test
  void whenRedisIsDownHistoryIsStillRecordedAndTheLatestPositionIsDropped() {
    when(redis.opsForValue()).thenThrow(new IllegalStateException("redis down"));

    service.reportLocation(user, fix(START));

    verify(repository).save(eq(user), any());
    assertThat(service.latestPosition(user)).isEmpty();
  }

  @Test
  void moreThanTwoFixesInOneSecondGet429() {
    service.reportLocation(user, fix(START));
    service.reportLocation(user, fix(START));
    assertThatThrownBy(() -> service.reportLocation(user, fix(START)))
        .isInstanceOf(TooManyLocationsException.class);

    // The next second the counter is new.
    clock.advance(Duration.ofSeconds(1));
    service.reportLocation(user, fix(clock.instant()));
  }
}
