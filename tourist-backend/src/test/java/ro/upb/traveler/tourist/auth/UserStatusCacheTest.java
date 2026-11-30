package ro.upb.traveler.tourist.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;

/** When Redis is down the resolver uses the database and the request does not fail. */
class UserStatusCacheTest {

  private final StringRedisTemplate redis = mock(StringRedisTemplate.class);

  @SuppressWarnings("unchecked")
  private final ValueOperations<String, String> values = mock(ValueOperations.class);

  private final AppUserRepository users = mock(AppUserRepository.class);
  private final CurrentUserResolver resolver =
      new CurrentUserResolver(new UserStatusCache(redis), users);

  private static final UUID ID = UUID.randomUUID();

  @Test
  void fallsBackToTheDatabaseWhenRedisIsDown() {
    given(redis.opsForValue()).willThrow(new RedisConnectionFailureException("down"));
    given(users.findByIdentity("iss", "sub"))
        .willReturn(Optional.of(new AppUser(ID, AccountStatus.ACTIVE, true)));

    assertThat(resolver.resolve("iss", "sub")).contains(new CurrentUser(ID, AccountStatus.ACTIVE));
  }

  @Test
  void aCacheHitDoesNotTouchTheDatabase() {
    given(redis.opsForValue()).willReturn(values);
    given(values.get(UserStatusCache.identityKey("iss", "sub"))).willReturn(ID.toString());
    given(values.get(UserStatusCache.statusKey(ID))).willReturn("profile_pending");

    assertThat(resolver.resolve("iss", "sub"))
        .contains(new CurrentUser(ID, AccountStatus.PROFILE_PENDING));
    verify(users, never()).findByIdentity(any(), any());
  }

  @Test
  void aMissIsFilledFromTheDatabase() {
    given(redis.opsForValue()).willReturn(values);
    given(users.findByIdentity("iss", "sub"))
        .willReturn(Optional.of(new AppUser(ID, AccountStatus.ACTIVE, true)));

    resolver.resolve("iss", "sub");

    verify(values).set(UserStatusCache.statusKey(ID), "active", UserStatusCache.TTL);
  }

  @Test
  void evictStatusRemovesOnlyTheStatusAndIgnoresARedisOutage() {
    new UserStatusCache(redis).evictStatus(ID);
    verify(redis).delete(UserStatusCache.statusKey(ID));

    given(redis.delete(UserStatusCache.statusKey(ID)))
        .willThrow(new RedisConnectionFailureException("down"));
    new UserStatusCache(redis).evictStatus(ID);
  }
}
