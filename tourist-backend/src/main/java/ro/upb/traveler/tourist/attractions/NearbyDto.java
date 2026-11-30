package ro.upb.traveler.tourist.attractions;

import java.util.List;

/** The unclaimed, open attractions within a radius, nearest first. */
record NearbyDto(int radiusM, List<AttractionDto> attractions) {}
