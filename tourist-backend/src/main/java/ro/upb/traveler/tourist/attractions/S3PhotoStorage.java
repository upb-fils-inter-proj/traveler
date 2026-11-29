package ro.upb.traveler.tourist.attractions;

import java.net.URI;
import java.time.Duration;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.DisposableBean;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.core.checksums.RequestChecksumCalculation;
import software.amazon.awssdk.core.checksums.ResponseChecksumValidation;
import software.amazon.awssdk.core.exception.SdkException;
import software.amazon.awssdk.http.urlconnection.UrlConnectionHttpClient;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.NoSuchKeyException;
import software.amazon.awssdk.services.s3.model.S3Exception;

/**
 * Reads photos from an S3-compatible object storage. The admin backend writes them and creates the
 * bucket. If the storage is not configured or cannot be reached the application still starts and
 * the photo endpoint answers 503.
 */
@Component
@EnableConfigurationProperties(S3Properties.class)
class S3PhotoStorage implements PhotoStorage, DisposableBean {

  private static final Logger log = LoggerFactory.getLogger(S3PhotoStorage.class);

  private final S3Client client;
  private final String bucket;

  S3PhotoStorage(S3Properties properties) {
    this.bucket = properties.bucket();
    if (!properties.isConfigured()) {
      log.warn("Photo storage is not configured (traveler.s3.*): the photo endpoint answers 503");
      this.client = null;
      return;
    }
    this.client =
        S3Client.builder()
            .endpointOverride(URI.create(properties.endpoint()))
            .region(
                Region.of(
                    StringUtils.hasText(properties.region()) ? properties.region() : "us-east-1"))
            .credentialsProvider(
                StaticCredentialsProvider.create(
                    AwsBasicCredentials.create(properties.accessKey(), properties.secretKey())))
            .forcePathStyle(true)
            // Recent SDKs send CRC checksums that some S3-compatible servers reject.
            .requestChecksumCalculation(RequestChecksumCalculation.WHEN_REQUIRED)
            .responseChecksumValidation(ResponseChecksumValidation.WHEN_REQUIRED)
            .httpClientBuilder(
                UrlConnectionHttpClient.builder()
                    .connectionTimeout(Duration.ofSeconds(2))
                    .socketTimeout(Duration.ofSeconds(10)))
            .overrideConfiguration(o -> o.apiCallTimeout(Duration.ofSeconds(20)))
            .build();
  }

  @Override
  public Optional<Photo> open(String key) {
    if (client == null) {
      throw new StorageUnavailableException(null);
    }
    try {
      var object = client.getObject(b -> b.bucket(bucket).key(key));
      return Optional.of(new Photo(object, object.response().contentLength()));
    } catch (NoSuchKeyException e) {
      return Optional.empty();
    } catch (S3Exception e) {
      if (e.statusCode() == 404) {
        return Optional.empty();
      }
      log.warn("Photo storage request failed: {}", e.toString());
      throw new StorageUnavailableException(e);
    } catch (SdkException e) {
      log.warn("Photo storage request failed: {}", e.toString());
      throw new StorageUnavailableException(e);
    }
  }

  @Override
  public void destroy() {
    if (client != null) {
      client.close();
    }
  }
}
