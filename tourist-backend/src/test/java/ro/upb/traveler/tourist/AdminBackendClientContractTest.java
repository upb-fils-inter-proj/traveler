package ro.upb.traveler.tourist;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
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
}
