package ro.upb.traveler.tourist.account;

import java.util.List;

/** One page of {@link AccountSummary}, counted from page 0. */
public record AccountPage(
    List<AccountSummary> items, int page, int size, long totalItems, int totalPages) {}
