package ro.upb.traveler.admin.authentik;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Access to the authentik admin API. {@code apiUrl} is the internal address including {@code
 * /api/v3}. {@code publicUrl} is the address staff use in their browser; the setup links are
 * rewritten to it, because authentik builds them from the host of the API request.
 */
@ConfigurationProperties("traveler.authentik")
public record AuthentikProperties(
    String apiUrl,
    String apiToken,
    String adminGroup,
    String partnerGroup,
    String publicUrl,
    String setupLinkDuration) {

  public static final String DEFAULT_ADMIN_GROUP = "traveler-administrators";
  public static final String DEFAULT_PARTNER_GROUP = "traveler-partners";

  public boolean configured() {
    return notBlank(apiUrl) && notBlank(apiToken);
  }

  public String adminGroupName() {
    return notBlank(adminGroup) ? adminGroup : DEFAULT_ADMIN_GROUP;
  }

  public String partnerGroupName() {
    return notBlank(partnerGroup) ? partnerGroup : DEFAULT_PARTNER_GROUP;
  }

  private static boolean notBlank(String value) {
    return value != null && !value.isBlank();
  }
}
