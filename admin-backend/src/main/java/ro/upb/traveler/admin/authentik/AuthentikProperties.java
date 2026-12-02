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
    String partnerAdminGroup,
    String publicUrl,
    String setupLinkDuration) {

  public static final String DEFAULT_ADMIN_GROUP = "traveler-administrators";
  public static final String DEFAULT_PARTNER_GROUP = "traveler-partners";
  public static final String DEFAULT_PARTNER_ADMIN_GROUP = "traveler-partner-admins";

  public boolean configured() {
    return notBlank(apiUrl) && notBlank(apiToken);
  }

  public String adminGroupName() {
    return notBlank(adminGroup) ? adminGroup : DEFAULT_ADMIN_GROUP;
  }

  public String partnerGroupName() {
    return notBlank(partnerGroup) ? partnerGroup : DEFAULT_PARTNER_GROUP;
  }

  /** Partner admins: like administrators they must use two-factor authentication. */
  public String partnerAdminGroupName() {
    return notBlank(partnerAdminGroup) ? partnerAdminGroup : DEFAULT_PARTNER_ADMIN_GROUP;
  }

  /** The names of every Traveler staff group. */
  public java.util.List<String> staffGroupNames() {
    return java.util.List.of(adminGroupName(), partnerGroupName(), partnerAdminGroupName());
  }

  private static boolean notBlank(String value) {
    return value != null && !value.isBlank();
  }
}
