package ro.upb.traveler.tourist.attractions;

import java.util.List;

/**
 * The attraction catalogue in one language, as cached in Redis. Removed attractions are not in it.
 * {@code version} is the highest attraction version of the admin database, removed ones included,
 * so it also changes when an attraction is removed.
 *
 * <p>{@code patchTag} is 0 for a catalogue as the admin backend sent it. A copy patched with a
 * danger flag (US-09) keeps the admin {@code version} but gets a tag derived from the danger state
 * of its attractions, so the version a phone sees differs from the unpatched one and from the one
 * after the flag is cleared, on every node and after a restart.
 */
record Catalog(long version, long patchTag, List<CatalogAttraction> attractions) {

  /** Largest tag; the tag is 0 (unpatched) or in 1..MAX_PATCH_TAG. */
  static final long MAX_PATCH_TAG = 99_999L;

  Catalog(long version, List<CatalogAttraction> attractions) {
    this(version, 0, attractions);
  }
}
