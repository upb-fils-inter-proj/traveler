package ro.upb.traveler.tourist.outbox;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

import com.atlassian.oai.validator.OpenApiInteractionValidator;
import com.atlassian.oai.validator.model.SimpleRequest;
import com.atlassian.oai.validator.model.SimpleResponse;
import com.atlassian.oai.validator.report.ValidationReport;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.databind.json.JsonMapper;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.http.converter.json.MappingJackson2HttpMessageConverter;
import org.springframework.mock.http.client.MockClientHttpRequest;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.transaction.support.TransactionOperations;
import org.springframework.web.client.RestClient;
import ro.upb.traveler.tourist.adminclient.ApiClient;
import ro.upb.traveler.tourist.adminclient.api.InternalApi;

/**
 * Consumer side of POST /internal/v1/events: the request the sender really puts on the wire must be
 * valid for api/internal-api.yaml, and so must the answers the sender is tested against.
 */
@Tag("contract")
class OutboxContractTest {

  private static final String PATH = "/internal/v1/events";
  private static final String ANSWER = "{\"accepted\":3,\"duplicates\":1}";

  private final OpenApiInteractionValidator validator =
      OpenApiInteractionValidator.createFor("internal-api.yaml").build();

  @Test
  void theRequestOfTheSenderIsValidForTheContract() {
    InMemoryOutbox outbox = new InMemoryOutbox();
    outbox.addClaim();
    outbox.addClaim();
    outbox.add("claim", "{\"attractionId\":\"0f8fad5b-d9cb-469f-a165-70867728950e\",\"points\":0}");
    outbox.add(
        "redemption",
        "{\"rewardId\":\"7c9e6679-7425-40de-944b-e07fc1f90ae7\","
            + "\"partnerId\":\"0f8fad5b-d9cb-469f-a165-70867728950e\",\"points\":150}");
    AtomicReference<String> sent = new AtomicReference<>();
    // Like the one of Spring Boot: dates are written as ISO-8601 text, not as numbers.
    ObjectMapper mapper =
        JsonMapper.builder()
            .findAndAddModules()
            .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS)
            .build();
    RestClient.Builder builder =
        RestClient.builder()
            .baseUrl("http://admin-backend")
            .messageConverters(
                converters -> converters.add(0, new MappingJackson2HttpMessageConverter(mapper)));
    MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
    server
        .expect(requestTo("http://admin-backend" + PATH))
        .andExpect(method(HttpMethod.POST))
        .andExpect(request -> {
          assertThat(request.getHeaders().getContentType()).isEqualTo(MediaType.APPLICATION_JSON);
          sent.set(((MockClientHttpRequest) request).getBodyAsString());
        })
        .andRespond(withSuccess(ANSWER, MediaType.APPLICATION_JSON));
    OutboxSender sender =
        new OutboxSender(
            outbox,
            new InternalApi(new ApiClient(builder.build())),
            mapper,
            TransactionOperations.withoutTransaction(),
            Clock.fixed(Instant.parse("2026-11-29T12:00:00Z"), java.time.ZoneOffset.UTC),
            500,
            Duration.ofSeconds(10),
            Duration.ofMinutes(5));

    assertThat(sender.sendBatch()).isEqualTo(4);

    server.verify();
    ValidationReport report =
        validator.validate(
            SimpleRequest.Builder.post(PATH)
                .withContentType(MediaType.APPLICATION_JSON_VALUE)
                .withBody(sent.get())
                .build(),
            SimpleResponse.Builder.status(200)
                .withContentType(MediaType.APPLICATION_JSON_VALUE)
                .withBody(ANSWER)
                .build());
    assertThat(report.hasErrors()).as(report + "\n" + sent.get()).isFalse();
  }

  @Test
  void aBatchWithAnUnknownTypeIsInvalidForTheContract() {
    ValidationReport report =
        validator.validateRequest(
            SimpleRequest.Builder.post(PATH)
                .withContentType(MediaType.APPLICATION_JSON_VALUE)
                .withBody(
                    """
                    {"events":[{"eventId":"6c0a2f7e-3b1d-4f3e-9d0a-5d1c2b7a9e11","type":"teleport",
                    "occurredAt":"2026-11-29T10:15:30Z","payload":{}}]}
                    """)
                .build());

    assertThat(report.hasErrors()).isTrue();
  }
}
