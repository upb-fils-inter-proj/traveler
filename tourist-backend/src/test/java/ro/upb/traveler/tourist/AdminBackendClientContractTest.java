package ro.upb.traveler.tourist;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withNoContent;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

import com.atlassian.oai.validator.OpenApiInteractionValidator;
import com.atlassian.oai.validator.model.SimpleRequest;
import com.atlassian.oai.validator.model.SimpleResponse;
import com.atlassian.oai.validator.report.ValidationReport;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;
import ro.upb.traveler.tourist.adminclient.ApiClient;
import ro.upb.traveler.tourist.adminclient.api.InternalApi;
import ro.upb.traveler.tourist.adminclient.model.AttractionChanges;
import ro.upb.traveler.tourist.adminclient.model.InternalAttraction;
import ro.upb.traveler.tourist.adminclient.model.InternalReward;
import ro.upb.traveler.tourist.adminclient.model.RewardChanges;
import ro.upb.traveler.tourist.adminclient.model.ServiceStatus;

/**
 * Consumer side of the contract between the backends. The client is generated from
 * api/internal-api.yaml, and the answer it is tested against must itself be valid for that
 * contract.
 */
@Tag("contract")
class AdminBackendClientContractTest {

  private static final String STATUS_PATH = "/internal/v1/status";
  private static final String STATUS_BODY = "{\"service\":\"admin-backend\",\"status\":\"UP\"}";

  private static final String ATTRACTIONS_PATH = "/internal/v1/attractions";
  private static final String ATTRACTIONS_BODY =
      """
      {"version":42,"attractions":[{"id":"0f8fad5b-d9cb-469f-a165-70867728950e","status":"open",
      "location":{"lat":45.36009,"lon":25.54273},"pointValue":10,"visitMinutes":15,
      "dangerRadiusM":100,"dangerFlag":false,"dangerMessage":null,"qrVersion":1,
      "photoKey":"attractions/0f8fad5b-d9cb-469f-a165-70867728950e/7c9e6679.webp","version":42,
      "translations":{"ro":{"name":"Castelul Peleș","description":"Castel în Sinaia","history":null},
      "en":{"name":"Peleș Castle","description":"A castle in Sinaia","history":null}}},
      {"id":"1f8fad5b-d9cb-469f-a165-70867728950e","status":"removed",
      "location":{"lat":45.0,"lon":25.0},"pointValue":5,"visitMinutes":15,
      "dangerRadiusM":100,"dangerFlag":true,"dangerMessage":"Rockfall","qrVersion":2,
      "photoKey":null,"version":41,
      "translations":{"ro":{"name":"A","description":"B","history":"C"},
      "en":{"name":"D","description":"E","history":null}}}]}
      """;

  private static final String REWARDS_PATH = "/internal/v1/rewards";
  private static final String REWARDS_BODY =
      """
      {"version":17,"rewards":[{"id":"7c9e6679-7425-40de-944b-e07fc1f90ae7","status":"active",
      "title":"Free coffee","description":"One coffee of your choice","pointCost":150,
      "voucherValidDays":30,"availableFrom":null,"availableUntil":"2027-06-30T21:00:00Z",
      "version":17,"locations":[{"partnerId":"0f8fad5b-d9cb-469f-a165-70867728950e",
      "name":"Cafe Central","address":"Strada Republicii 1, Brasov",
      "location":{"lat":45.64,"lon":25.59}}]},
      {"id":"8c9e6679-7425-40de-944b-e07fc1f90ae7","status":"deactivated",
      "title":"Old offer","description":"Gone","pointCost":10,"voucherValidDays":7,
      "availableFrom":null,"availableUntil":null,"version":16,"locations":[]}]}
      """;

  private final OpenApiInteractionValidator validator =
      OpenApiInteractionValidator.createFor("internal-api.yaml").build();

  @Test
  void clientCallsTheDocumentedStatusOperation() {
    RestClient.Builder builder = RestClient.builder().baseUrl("http://admin-backend");
    MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
    server
        .expect(requestTo("http://admin-backend" + STATUS_PATH))
        .andExpect(method(HttpMethod.GET))
        .andRespond(withSuccess(STATUS_BODY, MediaType.APPLICATION_JSON));

    InternalApi api = new InternalApi(new ApiClient(builder.build()));
    ServiceStatus status = api.getStatus();

    assertThat(status.getService()).isEqualTo("admin-backend");
    assertThat(status.getStatus()).isEqualTo(ServiceStatus.StatusEnum.UP);
    server.verify();
  }

  @Test
  void requestAndAnswerUsedInTheTestAreValidForTheContract() {
    ValidationReport report =
        validator.validate(
            SimpleRequest.Builder.get(STATUS_PATH).build(),
            SimpleResponse.Builder.status(200)
                .withContentType(MediaType.APPLICATION_JSON_VALUE)
                .withBody(STATUS_BODY)
                .build());

    assertThat(report.hasErrors()).as(report.toString()).isFalse();
  }

  @Test
  void clientCallsTheDocumentedAttractionsOperation() {
    RestClient.Builder builder = RestClient.builder().baseUrl("http://admin-backend");
    MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
    server
        .expect(requestTo("http://admin-backend" + ATTRACTIONS_PATH))
        .andExpect(method(HttpMethod.GET))
        .andRespond(withSuccess(ATTRACTIONS_BODY, MediaType.APPLICATION_JSON));
    server
        .expect(requestTo("http://admin-backend" + ATTRACTIONS_PATH + "?since=41"))
        .andExpect(method(HttpMethod.GET))
        .andRespond(withSuccess(ATTRACTIONS_BODY, MediaType.APPLICATION_JSON));

    InternalApi api = new InternalApi(new ApiClient(builder.build()));
    AttractionChanges all = api.getAttractions(null);
    api.getAttractions(41L);

    assertThat(all.getVersion()).isEqualTo(42);
    assertThat(all.getAttractions()).hasSize(2);
    InternalAttraction first = all.getAttractions().get(0);
    assertThat(first.getStatus()).isEqualTo(InternalAttraction.StatusEnum.OPEN);
    assertThat(first.getLocation().getLat()).isEqualTo(45.36009);
    assertThat(first.getTranslations().getRo().getName()).isEqualTo("Castelul Peleș");
    assertThat(first.getTranslations().getEn().getHistory()).isNull();
    assertThat(all.getAttractions().get(1).getStatus())
        .isEqualTo(InternalAttraction.StatusEnum.REMOVED);
    server.verify();
  }

  @Test
  void attractionsAnswerUsedInTheTestIsValidForTheContract() {
    ValidationReport report =
        validator.validate(
            SimpleRequest.Builder.get(ATTRACTIONS_PATH).withQueryParam("since", "41").build(),
            SimpleResponse.Builder.status(200)
                .withContentType(MediaType.APPLICATION_JSON_VALUE)
                .withBody(ATTRACTIONS_BODY)
                .build());

    assertThat(report.hasErrors()).as(report.toString()).isFalse();
  }

  @Test
  void clientCallsTheDocumentedRewardsOperation() {
    RestClient.Builder builder = RestClient.builder().baseUrl("http://admin-backend");
    MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
    server
        .expect(requestTo("http://admin-backend" + REWARDS_PATH))
        .andExpect(method(HttpMethod.GET))
        .andRespond(withSuccess(REWARDS_BODY, MediaType.APPLICATION_JSON));
    server
        .expect(requestTo("http://admin-backend" + REWARDS_PATH + "?since=16"))
        .andExpect(method(HttpMethod.GET))
        .andRespond(withSuccess(REWARDS_BODY, MediaType.APPLICATION_JSON));

    InternalApi api = new InternalApi(new ApiClient(builder.build()));
    RewardChanges all = api.getRewards(null);
    api.getRewards(16L);

    assertThat(all.getVersion()).isEqualTo(17);
    assertThat(all.getRewards()).hasSize(2);
    InternalReward coffee = all.getRewards().get(0);
    assertThat(coffee.getStatus()).isEqualTo(InternalReward.StatusEnum.ACTIVE);
    assertThat(coffee.getPointCost()).isEqualTo(150);
    assertThat(coffee.getVoucherValidDays()).isEqualTo(30);
    assertThat(coffee.getAvailableFrom()).isNull();
    assertThat(coffee.getLocations()).hasSize(1);
    assertThat(coffee.getLocations().get(0).getName()).isEqualTo("Cafe Central");
    assertThat(coffee.getLocations().get(0).getLocation().getLon()).isEqualTo(25.59);
    InternalReward old = all.getRewards().get(1);
    assertThat(old.getStatus()).isEqualTo(InternalReward.StatusEnum.DEACTIVATED);
    assertThat(old.getLocations()).isEmpty();
    server.verify();
  }

  @Test
  void rewardsAnswerUsedInTheTestIsValidForTheContract() {
    ValidationReport report =
        validator.validate(
            SimpleRequest.Builder.get(REWARDS_PATH).withQueryParam("since", "16").build(),
            SimpleResponse.Builder.status(200)
                .withContentType(MediaType.APPLICATION_JSON_VALUE)
                .withBody(REWARDS_BODY)
                .build());

    assertThat(report.hasErrors()).as(report.toString()).isFalse();
  }

  @Test
  void aRewardsAnswerThatBreaksTheContractIsCaught() {
    String withoutLocations = REWARDS_BODY.replace("\"locations\":[]", "\"places\":[]");

    ValidationReport report =
        validator.validate(
            SimpleRequest.Builder.get(REWARDS_PATH).build(),
            SimpleResponse.Builder.status(200)
                .withContentType(MediaType.APPLICATION_JSON_VALUE)
                .withBody(withoutLocations)
                .build());

    assertThat(report.hasErrors()).isTrue();
  }

  private static final String SUBJECT = "6f1c2b1e-0000-4000-8000-000000000001";
  private static final String IDENTITY_PATH = "/internal/v1/identities/" + SUBJECT;
  private static final String CONFLICT_BODY =
      """
      {"type":"about:blank","title":"Conflict","status":409,
       "detail":"This account is a Traveler staff account and is not deleted here.",
       "code":"STAFF_ACCOUNT"}
      """;

  @Test
  void clientCallsTheDocumentedIdentityDeletion() {
    RestClient.Builder builder = RestClient.builder().baseUrl("http://admin-backend");
    MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
    server
        .expect(requestTo("http://admin-backend" + IDENTITY_PATH))
        .andExpect(method(HttpMethod.DELETE))
        .andRespond(withNoContent());

    new InternalApi(new ApiClient(builder.build()))
        .deleteTouristIdentity(java.util.UUID.fromString(SUBJECT));

    server.verify();
  }

  @Test
  void identityDeletionAnswersUsedInTheTestsAreValidForTheContract() {
    assertThat(
            validator
                .validate(
                    SimpleRequest.Builder.delete(IDENTITY_PATH).build(),
                    SimpleResponse.Builder.status(204).build())
                .hasErrors())
        .isFalse();
    ValidationReport conflict =
        validator.validate(
            SimpleRequest.Builder.delete(IDENTITY_PATH).build(),
            SimpleResponse.Builder.status(409)
                .withContentType("application/problem+json")
                .withBody(CONFLICT_BODY)
                .build());
    assertThat(conflict.hasErrors()).as(conflict.toString()).isFalse();
  }
}
