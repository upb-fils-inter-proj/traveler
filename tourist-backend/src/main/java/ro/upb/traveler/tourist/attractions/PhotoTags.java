package ro.upb.traveler.tourist.attractions;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;

/** A short tag derived from a photo key. The key changes whenever the photo is replaced. */
final class PhotoTags {

  private PhotoTags() {}

  static String of(String photoKey) {
    try {
      byte[] hash =
          MessageDigest.getInstance("SHA-256").digest(photoKey.getBytes(StandardCharsets.UTF_8));
      return HexFormat.of().formatHex(hash, 0, 8);
    } catch (NoSuchAlgorithmException e) {
      throw new IllegalStateException(e);
    }
  }
}
