package ro.upb.traveler.tourist.attractions;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class RouteCandidateSourceTest {

  private final AttractionCatalogService catalogs = mock(AttractionCatalogService.class);
  private final ClaimRepository claims = mock(ClaimRepository.class);
  private final RouteCandidateSource source = new RouteCandidateSource(catalogs, claims);

  private final UUID user = UUID.randomUUID();
  private final UUID open = UUID.randomUUID();
  private final UUID claimed = UUID.randomUUID();
  private final UUID closed = UUID.randomUUID();
  private final UUID dangerous = UUID.randomUUID();

  private CatalogAttraction attraction(UUID id, String status, boolean danger, String name) {
    return new CatalogAttraction(
        id,
        status,
        45.0,
        25.0,
        12,
        20,
        danger,
        danger ? "Rockfall" : null,
        100,
        1,
        null,
        name,
        "d",
        null);
  }

  @Test
  void keepsOnlyOpenSafeUnclaimedAttractions() {
    when(claims.claimedAttractionIds(user)).thenReturn(Set.of(claimed));
    when(catalogs.get(Language.EN))
        .thenReturn(
            new Catalog(
                3,
                List.of(
                    attraction(open, "open", false, "Open"),
                    attraction(claimed, "open", false, "Claimed"),
                    attraction(closed, "closed", false, "Closed"),
                    attraction(dangerous, "open", true, "Danger"))));

    List<RouteCandidate> result = source.candidates(user, "en");

    assertThat(result).containsExactly(new RouteCandidate(open, "Open", 45.0, 25.0, 12, 20));
    verify(claims).claimedAttractionIds(user);
  }

  @Test
  void aBadLanguageIsRejected() {
    assertThatThrownBy(() -> source.candidates(user, "fr"))
        .isInstanceOf(InvalidRequestException.class);
  }
}
