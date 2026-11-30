package ro.upb.traveler.tourist.attractions;

import java.util.UUID;

/**
 * An attraction of the cached catalogue, with the texts of one language. It also keeps the fields
 * that other features need (QR version, photo key) so they do not have to ask the admin backend.
 */
record CatalogAttraction(
    UUID id,
    String status,
    double lat,
    double lon,
    int pointValue,
    int visitMinutes,
    boolean dangerFlag,
    String dangerMessage,
    int dangerRadiusM,
    int qrVersion,
    String photoKey,
    String name,
    String description,
    String history) {

  boolean isOpen() {
    return "open".equals(status);
  }
}
