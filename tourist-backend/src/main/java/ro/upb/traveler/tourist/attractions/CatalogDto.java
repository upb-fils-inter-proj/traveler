package ro.upb.traveler.tourist.attractions;

import java.util.List;

/**
 * The catalogue for one tourist. {@code version} is an opaque number: the app stores it and sends
 * it back as {@code version}. It changes when the catalogue or the tourist's claims change.
 */
record CatalogDto(long version, List<AttractionDto> attractions) {}
