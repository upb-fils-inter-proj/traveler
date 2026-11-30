package ro.upb.traveler.tourist.attractions;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.util.StringUtils;

/**
 * S3-compatible object storage, reached with path-style requests. Same names as the admin backend.
 */
@ConfigurationProperties("traveler.s3")
public record S3Properties(
    String endpoint, String region, String bucket, String accessKey, String secretKey) {

  public boolean isConfigured() {
    return StringUtils.hasText(endpoint)
        && StringUtils.hasText(bucket)
        && StringUtils.hasText(accessKey)
        && StringUtils.hasText(secretKey);
  }
}
