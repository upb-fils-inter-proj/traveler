package ro.upb.traveler.tourist.attractions;

import java.util.List;

/**
 * The attraction catalogue in one language, as cached in Redis. Removed attractions are not in it.
 * {@code version} is the highest attraction version of the admin database, removed ones included,
 * so it also changes when an attraction is removed.
 */
record Catalog(long version, List<CatalogAttraction> attractions) {}
