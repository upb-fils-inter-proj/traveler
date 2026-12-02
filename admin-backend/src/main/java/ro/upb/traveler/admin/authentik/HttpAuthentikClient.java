package ro.upb.traveler.admin.authentik;

import com.fasterxml.jackson.annotation.JsonProperty;
import io.github.resilience4j.circuitbreaker.CallNotPermittedException;
import java.net.URI;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Supplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.MediaType;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;

/**
 * authentik admin API over HTTP. The token and the recovery links are never logged; failures are
 * logged with the HTTP status only.
 */
class HttpAuthentikClient implements AuthentikClient {

  private static final Logger log = LoggerFactory.getLogger(HttpAuthentikClient.class);

  static final String USER_PATH = AuthentikUser.STAFF_PATH;
  private static final int PAGE_SIZE = 100;
  private static final int MAX_PAGES = 20;

  private final RestClient rest;
  private final AuthentikProperties properties;

  HttpAuthentikClient(RestClient rest, AuthentikProperties properties) {
    this.rest = rest;
    this.properties = properties;
  }

  @Override
  public void ping() {
    if (!properties.configured()) {
      return;
    }
    call(() ->
        rest.get()
            .uri("/core/users/?page_size=1&include_groups=false")
            .retrieve()
            .toBodilessEntity());
  }

  @Override
  public Optional<AuthentikUser> findByEmailOrUsername(String email) {
    Optional<AuthentikUser> byUsername = firstUser("username", email);
    return byUsername.isPresent() ? byUsername : firstUser("email", email);
  }

  @Override
  public Optional<AuthentikUser> findByUuid(String uuid) {
    return firstUser("uuid", uuid);
  }

  private Optional<AuthentikUser> firstUser(String filter, String value) {
    Page<UserDto> page =
        call(() ->
            rest.get()
                .uri("/core/users/?" + filter + "={value}&include_groups=false&page_size=5", value)
                .retrieve()
                .body(new ParameterizedTypeReference<Page<UserDto>>() {}));
    List<AuthentikUser> users = results(page).stream().map(UserDto::toUser).toList();
    // Every match must be staff (an email is not unique in authentik): the user found here is the
    // only one the staff flows ever change, so this is where everybody else is refused.
    users.forEach(AuthentikUser::requireTravelerStaff);
    return users.stream().findFirst();
  }

  @Override
  public Optional<AuthentikUser> findTouristByUuid(String uuid) {
    Page<UserDto> page =
        call(() ->
            rest.get()
                .uri("/core/users/?uuid={uuid}&include_groups=true&page_size=2", uuid)
                .retrieve()
                .body(new ParameterizedTypeReference<Page<UserDto>>() {}));
    List<String> staffGroups = properties.staffGroupNames();
    List<UserDto> found =
        results(page).stream().filter(user -> uuid.equalsIgnoreCase(user.uuid())).toList();
    if (found.stream().anyMatch(user -> user.groupsObj() == null)) {
      // Without the groups the staff rule cannot be applied: refuse to go on.
      throw new AuthentikException("authentik answered without the groups of the user");
    }
    found.forEach(user -> user.toUser().requireTourist(user.groupNames(), staffGroups));
    return found.stream().findFirst().map(UserDto::toUser);
  }

  @Override
  public void deleteUser(int pk) {
    try {
      call(() -> rest.delete().uri("/core/users/{pk}/", pk).retrieve().toBodilessEntity());
    } catch (Rejected rejected) {
      if (rejected.status != HttpStatus.NOT_FOUND.value()) {
        throw rejected;
      }
    }
  }

  @Override
  public AuthentikUser createUser(String email, String name) {
    Map<String, Object> body = new LinkedHashMap<>();
    body.put("username", email);
    body.put("name", name);
    body.put("email", email);
    body.put("is_active", true);
    body.put("path", USER_PATH);
    try {
      UserDto created =
          call(() ->
              rest.post()
                  .uri("/core/users/")
                  .contentType(MediaType.APPLICATION_JSON)
                  .body(body)
                  .retrieve()
                  .body(UserDto.class));
      if (created == null || created.uuid() == null) {
        throw new AuthentikException("authentik answered without a user");
      }
      return created.toUser();
    } catch (Rejected rejected) {
      throw new AuthentikConflictException(
          "authentik rejected the new user (" + rejected.status + ")");
    }
  }

  @Override
  public void setActive(int pk, boolean active) {
    call(() ->
        rest.patch()
            .uri("/core/users/{pk}/", pk)
            .contentType(MediaType.APPLICATION_JSON)
            .body(Map.of("is_active", active))
            .retrieve()
            .toBodilessEntity());
  }

  @Override
  public Map<String, String> namesOfStaff() {
    Map<String, String> names = new LinkedHashMap<>();
    for (int page = 1; page <= MAX_PAGES; page++) {
      int current = page;
      Page<UserDto> users =
          call(() ->
              rest.get()
                  .uri(
                      "/core/users/?groups_by_name={admin}&groups_by_name={partner}"
                          + "&groups_by_name={partnerAdmin}&include_groups=false&page_size="
                          + PAGE_SIZE
                          + "&page={page}",
                      properties.adminGroupName(),
                      properties.partnerGroupName(),
                      properties.partnerAdminGroupName(),
                      current)
                  .retrieve()
                  .body(new ParameterizedTypeReference<Page<UserDto>>() {}));
      for (UserDto user : results(users)) {
        if (user.uuid() != null) {
          names.put(user.uuid(), user.name());
        }
      }
      if (users == null || users.pagination() == null || users.pagination().next() <= current) {
        break;
      }
    }
    return names;
  }

  @Override
  public void addToGroup(int pk, String groupName) {
    String group = groupUuid(groupName);
    call(() ->
        rest.post()
            .uri("/core/groups/{group}/add_user/", group)
            .contentType(MediaType.APPLICATION_JSON)
            .body(Map.of("pk", pk))
            .retrieve()
            .toBodilessEntity());
  }

  @Override
  public void removeFromGroup(int pk, String groupName) {
    String group = groupUuid(groupName);
    call(() ->
        rest.post()
            .uri("/core/groups/{group}/remove_user/", group)
            .contentType(MediaType.APPLICATION_JSON)
            .body(Map.of("pk", pk))
            .retrieve()
            .toBodilessEntity());
  }

  private String groupUuid(String name) {
    Page<GroupDto> groups =
        call(() ->
            rest.get()
                .uri("/core/groups/?name={name}&include_users=false", name)
                .retrieve()
                .body(new ParameterizedTypeReference<Page<GroupDto>>() {}));
    return results(groups).stream()
        .filter(group -> name.equals(group.name()))
        .map(GroupDto::pk)
        .filter(Objects::nonNull)
        .findFirst()
        .orElseThrow(
            () -> new AuthentikException("The authentik group " + name + " does not exist"));
  }

  @Override
  public String createRecoveryLink(int pk) {
    RestClient.RequestBodySpec request =
        rest.post().uri("/core/users/{pk}/recovery/", pk).contentType(MediaType.APPLICATION_JSON);
    String duration = properties.setupLinkDuration();
    Link link =
        call(() ->
            (duration == null || duration.isBlank()
                    ? request
                    : request.body(Map.of("token_duration", duration)))
                .retrieve()
                .body(Link.class));
    if (link == null || link.link() == null || link.link().isBlank()) {
      throw new AuthentikException("authentik answered without a recovery link");
    }
    return publicLink(link.link());
  }

  /**
   * authentik builds the link from the host of the API request, which is its internal address. The
   * link is moved to the public URL.
   */
  String publicLink(String link) {
    String publicUrl = properties.publicUrl();
    if (publicUrl == null || publicUrl.isBlank()) {
      return link;
    }
    String base = publicUrl.replaceAll("/+$", "");
    URI uri = URI.create(link);
    if (uri.getScheme() == null) {
      return base + (link.startsWith("/") ? link : "/" + link);
    }
    String query = uri.getRawQuery() == null ? "" : "?" + uri.getRawQuery();
    return base + uri.getRawPath() + query;
  }

  private static <T> List<T> results(Page<T> page) {
    return page == null || page.results() == null ? List.of() : page.results();
  }

  /** Runs one call; every failure becomes an {@link AuthentikException}. */
  private <T> T call(Supplier<T> action) {
    if (!properties.configured()) {
      throw new AuthentikException("The authentik API is not configured");
    }
    try {
      return action.get();
    } catch (HttpClientErrorException e) {
      HttpStatusCode status = e.getStatusCode();
      if (status.isSameCodeAs(HttpStatus.UNAUTHORIZED)
          || status.isSameCodeAs(HttpStatus.FORBIDDEN)) {
        log.error(
            "authentik refused the service account of the admin backend ({})", status.value());
        throw new AuthentikException(
            "authentik refused the service account (" + status.value() + ")");
      }
      throw new Rejected(status.value());
    } catch (RestClientResponseException e) {
      log.warn("authentik answered {}", e.getStatusCode().value());
      throw new AuthentikException("authentik answered " + e.getStatusCode().value());
    } catch (CallNotPermittedException e) {
      // The circuit breaker is open: nothing was sent.
      throw new AuthentikException("authentik is not answering (circuit breaker open)", e);
    } catch (RestClientException e) {
      log.warn("authentik did not answer: {}", e.getClass().getSimpleName());
      throw new AuthentikException("authentik did not answer", e);
    }
  }

  /** A 4xx answer other than 401 and 403; only user creation treats it as a conflict. */
  private static final class Rejected extends AuthentikException {
    private final int status;

    Rejected(int status) {
      super("authentik rejected the request (" + status + ")");
      this.status = status;
    }
  }

  record Page<T>(List<T> results, Pagination pagination) {}

  record Pagination(int next) {}

  record UserDto(
      int pk,
      String uuid,
      String username,
      String name,
      String email,
      @JsonProperty("is_active") boolean active,
      @JsonProperty("is_superuser") boolean superuser,
      String type,
      String path,
      @JsonProperty("groups_obj") List<GroupRef> groupsObj) {
    List<String> groupNames() {
      return groupsObj == null ? List.of() : groupsObj.stream().map(GroupRef::name).toList();
    }

    AuthentikUser toUser() {
      return new AuthentikUser(pk, uuid, username, name, email, active, superuser, type, path);
    }
  }

  record GroupRef(String name) {}

  record GroupDto(String pk, String name) {}

  record Link(String link) {}
}
