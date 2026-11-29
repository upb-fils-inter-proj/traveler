package ro.upb.traveler.tourist.attractions;

import java.util.UUID;
import org.springframework.core.io.InputStreamResource;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.context.request.WebRequest;
import ro.upb.traveler.tourist.auth.CurrentUser;

/** The map: the attraction catalogue, distances, nearby attractions and photos. */
@RestController
class AttractionController {

  static final MediaType WEBP = MediaType.parseMediaType("image/webp");

  private final AttractionService attractions;
  private final PhotoStorage photos;

  AttractionController(AttractionService attractions, PhotoStorage photos) {
    this.attractions = attractions;
    this.photos = photos;
  }

  /**
   * The catalogue in one language. 304 when {@code version} is the version of the last answer; the
   * app omits it to get everything. With {@code lat} and {@code lon} every attraction has {@code
   * distanceM} and the list is sorted by it.
   */
  @GetMapping("/attractions")
  ResponseEntity<CatalogDto> list(
      CurrentUser user,
      @RequestParam(defaultValue = "ro") String lang,
      @RequestParam(required = false) Long version,
      @RequestParam(required = false) Double lat,
      @RequestParam(required = false) Double lon) {
    return attractions
        .list(user.id(), Language.parse(lang), version, Coordinates.optional(lat, lon))
        .map(ResponseEntity::ok)
        .orElseGet(() -> ResponseEntity.status(304).build());
  }

  /**
   * Unclaimed, open attractions within {@code radiusM} (default 50, at most 1000), nearest first.
   */
  @GetMapping("/attractions/nearby")
  NearbyDto nearby(
      CurrentUser user,
      @RequestParam Double lat,
      @RequestParam Double lon,
      @RequestParam(required = false) Integer radiusM,
      @RequestParam(defaultValue = "ro") String lang) {
    return attractions.nearby(
        user.id(), Language.parse(lang), Coordinates.required(lat, lon), radiusM);
  }

  /** The photo, streamed from the object storage. The ETag changes when the photo is replaced. */
  @GetMapping("/attractions/{id}/photo")
  ResponseEntity<InputStreamResource> photo(@PathVariable UUID id, WebRequest request) {
    String key = attractions.photoKey(id).orElse(null);
    if (key == null) {
      return ResponseEntity.notFound().build();
    }
    String etag = "\"" + PhotoTags.of(key) + "\"";
    if (request.checkNotModified(etag)) {
      return null;
    }
    PhotoStorage.Photo photo = photos.open(key).orElse(null);
    if (photo == null) {
      return ResponseEntity.notFound().build();
    }
    return ResponseEntity.ok()
        .contentType(WEBP)
        .contentLength(photo.length())
        .eTag(etag)
        .header(
            HttpHeaders.CACHE_CONTROL,
            CacheControl.maxAge(java.time.Duration.ofDays(1)).cachePublic().getHeaderValue())
        .body(new InputStreamResource(photo.content()));
  }
}
