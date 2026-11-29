package ro.upb.traveler.tourist.account;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.DisposableBean;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.stereotype.Component;
import ro.upb.traveler.tourist.attractions.S3Clients;
import ro.upb.traveler.tourist.attractions.S3Properties;
import software.amazon.awssdk.core.exception.SdkException;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.NoSuchKeyException;
import software.amazon.awssdk.services.s3.model.ObjectIdentifier;
import software.amazon.awssdk.services.s3.model.S3Exception;
import software.amazon.awssdk.services.s3.model.S3Object;

/**
 * Reads, writes and deletes the export files in the S3-compatible object storage of the photos
 * (traveler.s3.*, the same bucket and key as the admin backend, which creates the bucket). Without
 * the settings the application starts, export jobs fail and are retried, and the download answers
 * 503.
 */
@Component
@EnableConfigurationProperties(S3Properties.class)
class S3ExportStorage implements ExportStorage, DisposableBean {

  private static final Logger log = LoggerFactory.getLogger(S3ExportStorage.class);

  private final S3Client client;
  private final String bucket;

  S3ExportStorage(S3Properties properties) {
    this.bucket = properties.bucket();
    if (!properties.isConfigured()) {
      log.warn("Object storage is not configured (traveler.s3.*): data exports cannot be stored");
      this.client = null;
      return;
    }
    this.client = S3Clients.create(properties);
  }

  @Override
  public void put(String key, byte[] content) {
    call(() -> {
      client.putObject(
          b -> b.bucket(bucket).key(key).contentType("application/json"),
          RequestBody.fromBytes(content));
      return null;
    });
  }

  @Override
  public Optional<Stored> open(String key) {
    return call(() -> {
      try {
        var object = client.getObject(b -> b.bucket(bucket).key(key));
        return Optional.of(new Stored(object, object.response().contentLength()));
      } catch (NoSuchKeyException e) {
        return Optional.empty();
      } catch (S3Exception e) {
        if (e.statusCode() == 404) {
          return Optional.empty();
        }
        throw e;
      }
    });
  }

  @Override
  public void delete(String key) {
    call(() -> {
      client.deleteObject(b -> b.bucket(bucket).key(key));
      return null;
    });
  }

  @Override
  public void deletePrefix(String prefix) {
    call(() -> {
      List<ObjectIdentifier> keys = new ArrayList<>();
      for (var page : client.listObjectsV2Paginator(b -> b.bucket(bucket).prefix(prefix))) {
        for (S3Object object : page.contents()) {
          keys.add(ObjectIdentifier.builder().key(object.key()).build());
        }
      }
      for (int from = 0; from < keys.size(); from += 1000) {
        var batch = keys.subList(from, Math.min(from + 1000, keys.size()));
        client.deleteObjects(b -> b.bucket(bucket).delete(d -> d.objects(batch).quiet(true)));
      }
      return null;
    });
  }

  private <T> T call(java.util.function.Supplier<T> action) {
    if (client == null) {
      throw new ExportStorageUnavailableException(null);
    }
    try {
      return action.get();
    } catch (SdkException e) {
      // The message of an SDK error holds no user data: only the request and the status.
      log.warn("Export storage request failed: {}", e.toString());
      throw new ExportStorageUnavailableException(e);
    }
  }

  @Override
  public void destroy() {
    if (client != null) {
      client.close();
    }
  }
}
