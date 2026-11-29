package ro.upb.traveler.admin.inbox;

/** How many events of a batch were recorded and how many had been recorded before. */
public record BatchResult(int accepted, int duplicates) {}
