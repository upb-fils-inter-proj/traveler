package ro.upb.traveler.tourist.features;

import org.springframework.data.redis.core.RedisCallback;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

/** Pings Redis. The client has short timeouts (see spring.data.redis in application.yml). */
@Component
class RedisProbe implements DependencyProbe {

  private final StringRedisTemplate redis;

  RedisProbe(StringRedisTemplate redis) {
    this.redis = redis;
  }

  @Override
  public Dependency dependency() {
    return Dependency.REDIS;
  }

  @Override
  public void check() {
    redis.execute((RedisCallback<String>) connection -> connection.ping());
  }
}
