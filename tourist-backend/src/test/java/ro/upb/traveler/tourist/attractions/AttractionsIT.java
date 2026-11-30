package ro.upb.traveler.tourist.attractions;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.jayway.jsonpath.JsonPath;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.HttpHeaders;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.utility.DockerImageName;
import ro.upb.traveler.tourist.adminclient.model.InternalAttraction;
import ro.upb.traveler.tourist.adminclient.model.InternalAttraction.StatusEnum;
import ro.upb.traveler.tourist.attractions.StubServer.Answer;
import ro.upb.traveler.tourist.auth.TestTokens;

/**
 * The attraction endpoints against PostGIS and Redis, with a fake admin backend and a fake S3
 * endpoint (small HTTP servers, so the real SDK client and the generated admin client are used).
 */
@SpringBootTest
@AutoConfigureMockMvc
@Testcontainers
class AttractionsIT {

  private static final TestTokens TOKENS = new TestTokens();
  private static final StubServer ADMIN = new StubServer();
  private static final StubServer S3 = new StubServer();
  private static final ObjectMapper JSON = new ObjectMapper();

  @Container @ServiceConnection
  static final PostgreSQLContainer<?> POSTGRES =
      new PostgreSQLContainer<>(
          DockerImageName.parse("postgis/postgis:16-3.4").asCompatibleSubstituteFor("postgres"));

  @Container
  @ServiceConnection(name = "redis")
  static final GenericContainer<?> REDIS =
      new GenericContainer<>(DockerImageName.parse("redis:7.4-alpine")).withExposedPorts(6379);

  @DynamicPropertySource
  static void properties(DynamicPropertyRegistry registry) {
    registry.add("traveler.admin-backend.base-url", ADMIN::url);
    // The tests make the admin backend fail on purpose; the circuit breaker has its own tests.
    registry.add(
        "resilience4j.circuitbreaker.instances.adminBackend.minimumNumberOfCalls", () -> "100000");
    registry.add(
        "resilience4j.circuitbreaker.instances.objectStorage.minimumNumberOfCalls", () -> "100000");
    // Every request may ask the admin backend, so the tests can switch it off at once.
    registry.add("traveler.attractions.retry-backoff", () -> "0s");
    registry.add("traveler.s3.endpoint", S3::url);
    registry.add("traveler.s3.region", () -> "us-east-1");
    registry.add("traveler.s3.bucket", () -> "traveler");
    registry.add("traveler.s3.access-key", () -> "test-key");
    registry.add("traveler.s3.secret-key", () -> "test-secret");
  }

  @TestConfiguration
  static class TestConfig {
    @Bean
    @Primary
    JwtDecoder testJwtDecoder() {
      return TOKENS.decoder();
    }
  }

  @AfterAll
  static void stopStubs() {
    ADMIN.close();
    S3.close();
  }

  @Autowired private MockMvc mvc;
  @Autowired private JdbcTemplate jdbc;
  @Autowired private StringRedisTemplate redis;

  private final UUID peles = UUID.randomUUID();
  private final UUID monastery = UUID.randomUUID();
  private final UUID closedOne = UUID.randomUUID();
  private final UUID removedOne = UUID.randomUUID();
  private final String pelesPhotoKey = "attractions/" + UUID.randomUUID() + "/photo.webp";

  private String subject;
  private String userId;

  @BeforeEach
  void setUp() throws Exception {
    redis.delete(
        List.of(
            CatalogCache.freshKey(Language.RO),
            CatalogCache.freshKey(Language.EN),
            CatalogCache.lastKey(Language.RO),
            CatalogCache.lastKey(Language.EN)));
    ADMIN.resetRequests();
    adminServes(version(42));
    subject = "tourist-" + UUID.randomUUID();
    userId =
        JsonPath.read(
            mvc.perform(post("/auth/session").header(HttpHeaders.AUTHORIZATION, bearer()))
                .andExpect(status().isOk())
                .andReturn()
                .getResponse()
                .getContentAsString(),
            "$.userId");
  }

  private String bearer() {
    return "Bearer " + TOKENS.token(subject);
  }

  private String adminCatalogue(long version) throws Exception {
    InternalAttraction withPhoto =
        Fixtures.attraction(
            peles,
            StatusEnum.OPEN,
            Fixtures.PELES_LAT,
            Fixtures.PELES_LON,
            "Castelul Peleș",
            "Peleș Castle",
            pelesPhotoKey);
    return JSON.writeValueAsString(
        Fixtures.changes(
            version,
            withPhoto,
            Fixtures.open(
                monastery,
                Fixtures.MONASTERY_LAT,
                Fixtures.MONASTERY_LON,
                "Mănăstirea Sinaia",
                "Sinaia Monastery"),
            Fixtures.attraction(
                closedOne,
                StatusEnum.CLOSED,
                45.3601,
                25.5429,
                "Casa închisă",
                "Closed House",
                null),
            Fixtures.attraction(
                removedOne, StatusEnum.REMOVED, 45.3598, 25.5426, "Ștearsă", "Removed", null)));
  }

  private String version(long version) throws Exception {
    return adminCatalogue(version);
  }

  private void adminServes(String json) {
    ADMIN.answer(path ->
        path.startsWith("/internal/v1/attractions") ? Answer.json(json) : Answer.status(404));
  }

  private MvcResult getAttractions(String query) throws Exception {
    return mvc.perform(get("/attractions" + query).header(HttpHeaders.AUTHORIZATION, bearer()))
        .andReturn();
  }

  private static String body(MvcResult result) throws Exception {
    return result.getResponse().getContentAsString();
  }

  private void claim(UUID attraction) {
    jdbc.update(
        "insert into progress (user_id, attraction_id, points_awarded, source)"
            + " values (?::uuid, ?, 10, 'scan')",
        userId,
        attraction);
  }

  // Catalogue, caching and 304

  @Test
  void requiresAnAccessToken() throws Exception {
    mvc.perform(get("/attractions")).andExpect(status().isUnauthorized());
    mvc.perform(get("/attractions/nearby?lat=45&lon=25")).andExpect(status().isUnauthorized());
    mvc.perform(get("/attractions/" + peles + "/photo")).andExpect(status().isUnauthorized());
  }

  @Test
  void servesTheCatalogueThenAnswers304ForItsVersion() throws Exception {
    MvcResult first = getAttractions("?lang=ro");
    assertThat(first.getResponse().getStatus()).isEqualTo(200);
    String json = body(first);
    long version = ((Number) JsonPath.read(json, "$.version")).longValue();
    assertThat(version).isPositive();
    // Removed attractions are left out, closed ones stay.
    assertThat(JsonPath.<List<String>>read(json, "$.attractions[*].name"))
        .containsExactlyInAnyOrder("Castelul Peleș", "Mănăstirea Sinaia", "Casa închisă");
    assertThat(
            JsonPath.<List<String>>read(json, "$.attractions[?(@.name == 'Casa închisă')].status"))
        .containsExactly("closed");
    assertThat(
            JsonPath.<List<String>>read(
                json, "$.attractions[?(@.name == 'Castelul Peleș')].description"))
        .containsExactly("Descriere Castelul Peleș");

    mvc.perform(
            get("/attractions?lang=ro&version=" + version)
                .header(HttpHeaders.AUTHORIZATION, bearer()))
        .andExpect(status().isNotModified())
        .andExpect(content().string(""));

    // An older or different version gets the full answer.
    assertThat(getAttractions("?lang=ro&version=" + (version - 1)).getResponse().getStatus())
        .isEqualTo(200);
    // Both requests with a version were served from the cache: one call to the admin backend.
    assertThat(ADMIN.requests()).isEqualTo(1);
  }

  @Test
  void returnsEveryFieldOfTheCatalogueInTheRequestedLanguage() throws Exception {
    String en = body(getAttractions("?lang=en"));

    String base = "$.attractions[?(@.id == '" + peles + "')]";
    assertThat(JsonPath.<List<String>>read(en, base + ".name")).containsExactly("Peleș Castle");
    assertThat(JsonPath.<List<String>>read(en, base + ".description"))
        .containsExactly("About Peleș Castle");
    assertThat(JsonPath.<List<String>>read(en, base + ".history"))
        .containsExactly("History of Peleș Castle");
    assertThat(JsonPath.<List<Double>>read(en, base + ".location.lat"))
        .containsExactly(Fixtures.PELES_LAT);
    assertThat(JsonPath.<List<Double>>read(en, base + ".location.lon"))
        .containsExactly(Fixtures.PELES_LON);
    assertThat(JsonPath.<List<Integer>>read(en, base + ".pointValue")).containsExactly(10);
    assertThat(JsonPath.<List<Integer>>read(en, base + ".visitMinutes")).containsExactly(15);
    assertThat(JsonPath.<List<Boolean>>read(en, base + ".dangerFlag")).containsExactly(false);
    assertThat(JsonPath.<List<Integer>>read(en, base + ".dangerRadiusM")).containsExactly(100);
    assertThat(JsonPath.<List<String>>read(en, base + ".photoUrl"))
        .singleElement()
        .asString()
        .startsWith("/attractions/" + peles + "/photo?v=");
    assertThat(JsonPath.<List<Boolean>>read(en, base + ".claimed")).containsExactly(false);
    // No position was sent, so there is no distance.
    assertThat(en).doesNotContain("distanceM");
    // A attraction without a photo has no photo URL.
    assertThat(
            JsonPath.<List<Object>>read(
                en, "$.attractions[?(@.id == '" + monastery + "')].photoUrl"))
        .containsExactly((Object) null);
    // The other language has its own texts.
    assertThat(JsonPath.<List<String>>read(body(getAttractions("?lang=ro")), base + ".name"))
        .containsExactly("Castelul Peleș");
  }

  @Test
  void cachesTheCatalogueFor60SecondsAndKeepsALastCopyWithoutExpiry() throws Exception {
    getAttractions("?lang=ro");

    assertThat(redis.getExpire(CatalogCache.freshKey(Language.RO), TimeUnit.SECONDS))
        .isBetween(1L, 60L);
    assertThat(redis.getExpire(CatalogCache.freshKey(Language.EN), TimeUnit.SECONDS))
        .isBetween(1L, 60L);
    assertThat(redis.getExpire(CatalogCache.lastKey(Language.RO), TimeUnit.SECONDS)).isEqualTo(-1L);
    assertThat(redis.getExpire(CatalogCache.lastKey(Language.EN), TimeUnit.SECONDS)).isEqualTo(-1L);

    getAttractions("?lang=en");
    getAttractions("?lang=ro");
    assertThat(ADMIN.requests()).isEqualTo(1);

    // When the copy expires, the next request asks again and sees the change.
    redis.delete(CatalogCache.freshKey(Language.RO));
    adminServes(version(43));
    long version =
        ((Number) JsonPath.read(body(getAttractions("?lang=ro")), "$.version")).longValue();
    assertThat(ADMIN.requests()).isEqualTo(2);
    assertThat(version / AttractionService.CLAIMS_RANGE).isEqualTo(43);
  }

  @Test
  void aChangeOfTheCatalogueGivesANewVersionAndTheOldOneIsNotAccepted() throws Exception {
    long old = ((Number) JsonPath.read(body(getAttractions("")), "$.version")).longValue();
    redis.delete(CatalogCache.freshKey(Language.RO));
    adminServes(version(44));

    assertThat(getAttractions("?version=" + old).getResponse().getStatus()).isEqualTo(200);
  }

  @Test
  void theClaimedFlagFollowsTheClaimsOfTheCurrentUserOnly() throws Exception {
    String before = body(getAttractions(""));
    long versionBefore = ((Number) JsonPath.read(before, "$.version")).longValue();
    assertThat(JsonPath.<List<Boolean>>read(before, "$.attractions[*].claimed"))
        .containsOnly(false);

    claim(peles);

    // The catalogue did not change, but the claim did: no 304 for the old version.
    MvcResult after = getAttractions("?version=" + versionBefore);
    assertThat(after.getResponse().getStatus()).isEqualTo(200);
    String json = body(after);
    long versionAfter = ((Number) JsonPath.read(json, "$.version")).longValue();
    assertThat(versionAfter).isNotEqualTo(versionBefore);
    assertThat(
            JsonPath.<List<Boolean>>read(json, "$.attractions[?(@.id == '" + peles + "')].claimed"))
        .containsExactly(true);
    assertThat(
            JsonPath.<List<Boolean>>read(
                json, "$.attractions[?(@.id == '" + monastery + "')].claimed"))
        .containsExactly(false);
    assertThat(getAttractions("?version=" + versionAfter).getResponse().getStatus()).isEqualTo(304);

    // Another tourist has claimed nothing.
    String other = "other-" + UUID.randomUUID();
    mvc.perform(
            post("/auth/session")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + TOKENS.token(other)))
        .andExpect(status().isOk());
    mvc.perform(
            get("/attractions").header(HttpHeaders.AUTHORIZATION, "Bearer " + TOKENS.token(other)))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.attractions[?(@.claimed == true)]").isEmpty());
  }

  // Distances

  @Test
  void addsTheDistanceFromPostGisAndSortsByIt() throws Exception {
    // From Peleș Castle to the Sinaia Monastery: about 775 m (the straight line over the ground).
    String json = body(getAttractions("?lat=" + Fixtures.PELES_LAT + "&lon=" + Fixtures.PELES_LON));

    List<String> names = JsonPath.read(json, "$.attractions[*].name");
    assertThat(names).containsExactly("Castelul Peleș", "Casa închisă", "Mănăstirea Sinaia");
    List<Number> distances = JsonPath.read(json, "$.attractions[*].distanceM");
    assertThat(distances.get(0).doubleValue()).isCloseTo(0.0, within(0.1));
    assertThat(distances.get(1).doubleValue()).isBetween(20.0, 40.0);
    assertThat(distances.get(2).doubleValue()).isBetween(750.0, 820.0);
    // Same answer as the haversine formula on a sphere, within the spheroid's 0.5 %.
    double expected =
        haversineM(
            Fixtures.PELES_LAT, Fixtures.PELES_LON, Fixtures.MONASTERY_LAT, Fixtures.MONASTERY_LON);
    assertThat(distances.get(2).doubleValue()).isCloseTo(expected, within(expected * 0.005));
  }

  @Test
  void withAPositionTheAnswerIsNeverA304() throws Exception {
    long version = ((Number) JsonPath.read(body(getAttractions("")), "$.version")).longValue();

    MvcResult result = getAttractions("?version=" + version + "&lat=45.36&lon=25.54");

    assertThat(result.getResponse().getStatus()).isEqualTo(200);
    assertThat(body(result)).contains("distanceM");
  }

  @Test
  void badParametersAreAProblemDetailWith400() throws Exception {
    for (String query :
        List.of(
            "?lat=91&lon=25",
            "?lat=-91&lon=25",
            "?lat=45&lon=181",
            "?lat=45&lon=-180.5",
            "?lat=45",
            "?lon=25",
            "?lat=abc&lon=25",
            "?lat=NaN&lon=25",
            "?lang=fr",
            "?version=abc")) {
      mvc.perform(get("/attractions" + query).header(HttpHeaders.AUTHORIZATION, bearer()))
          .andExpect(status().isBadRequest())
          .andExpect(header().string("Content-Type", "application/problem+json"))
          .andExpect(jsonPath("$.status").value(400));
    }
    assertThat(getAttractions("?lat=90&lon=-180").getResponse().getStatus()).isEqualTo(200);
  }

  // Nearby

  @Test
  void nearbyReturnsTheUnclaimedOpenAttractionsWithin50MetersByDefault() throws Exception {
    // Standing at the castle: the castle (0 m) and the closed house (about 25 m, but closed).
    mvc.perform(
            get("/attractions/nearby?lat=" + Fixtures.PELES_LAT + "&lon=" + Fixtures.PELES_LON)
                .header(HttpHeaders.AUTHORIZATION, bearer()))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.radiusM").value(50))
        .andExpect(jsonPath("$.attractions.length()").value(1))
        .andExpect(jsonPath("$.attractions[0].id").value(peles.toString()))
        .andExpect(jsonPath("$.attractions[0].claimed").value(false))
        .andExpect(jsonPath("$.attractions[0].distanceM").isNumber());

    claim(peles);

    mvc.perform(
            get("/attractions/nearby?lat=" + Fixtures.PELES_LAT + "&lon=" + Fixtures.PELES_LON)
                .header(HttpHeaders.AUTHORIZATION, bearer()))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.attractions.length()").value(0));
  }

  @Test
  void nearbyHonoursTheRadiusAndSortsByDistance() throws Exception {
    claim(UUID.randomUUID());
    String url = "/attractions/nearby?lat=" + Fixtures.PELES_LAT + "&lon=" + Fixtures.PELES_LON;

    mvc.perform(get(url + "&radiusM=700").header(HttpHeaders.AUTHORIZATION, bearer()))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.attractions.length()").value(1));
    mvc.perform(get(url + "&radiusM=1000").header(HttpHeaders.AUTHORIZATION, bearer()))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.radiusM").value(1000))
        .andExpect(jsonPath("$.attractions.length()").value(2))
        .andExpect(jsonPath("$.attractions[0].id").value(peles.toString()))
        .andExpect(jsonPath("$.attractions[1].id").value(monastery.toString()))
        .andExpect(
            jsonPath("$.attractions[1].distanceM").value(org.hamcrest.Matchers.greaterThan(700.0)));
  }

  @Test
  void nearbyChecksItsParameters() throws Exception {
    for (String query :
        List.of(
            "?lat=45&lon=25&radiusM=1001",
            "?lat=45&lon=25&radiusM=0",
            "?lat=45&lon=25&radiusM=-5",
            "?lat=45&lon=25&radiusM=abc",
            "?lat=95&lon=25",
            "?lon=25",
            "?lat=45")) {
      mvc.perform(get("/attractions/nearby" + query).header(HttpHeaders.AUTHORIZATION, bearer()))
          .andExpect(status().isBadRequest())
          .andExpect(header().string("Content-Type", "application/problem+json"));
    }
  }

  // Admin backend down

  @Test
  void whenTheAdminBackendIsDownTheLastCopyIsServed() throws Exception {
    long version = ((Number) JsonPath.read(body(getAttractions("")), "$.version")).longValue();
    redis.delete(CatalogCache.freshKey(Language.RO));
    ADMIN.answer(path -> Answer.status(500));

    MvcResult result = getAttractions("");

    assertThat(result.getResponse().getStatus()).isEqualTo(200);
    assertThat(((Number) JsonPath.read(body(result), "$.version")).longValue()).isEqualTo(version);
    // The same version still gets 304 from the last copy.
    assertThat(getAttractions("?version=" + version).getResponse().getStatus()).isEqualTo(304);
  }

  @Test
  void withNoCopyAtAllAndTheAdminBackendDownTheAnswerIs503() throws Exception {
    ADMIN.answer(path -> Answer.status(500));

    mvc.perform(get("/attractions").header(HttpHeaders.AUTHORIZATION, bearer()))
        .andExpect(status().isServiceUnavailable())
        .andExpect(header().string("Content-Type", "application/problem+json"))
        .andExpect(jsonPath("$.status").value(503))
        .andExpect(jsonPath("$.detail").exists());
  }

  // Photos

  private static final byte[] PHOTO = "RIFF----WEBPVP8 fake".getBytes(StandardCharsets.UTF_8);

  private void s3Serves(String key, byte[] bytes) {
    S3.answer(path ->
        path.startsWith("/traveler/" + key)
            ? new Answer(200, "image/webp", bytes)
            : new Answer(
                404,
                "application/xml",
                "<Error><Code>NoSuchKey</Code><Message>no</Message></Error>"
                    .getBytes(StandardCharsets.UTF_8)));
  }

  @Test
  void streamsThePhotoFromObjectStorage() throws Exception {
    s3Serves(pelesPhotoKey, PHOTO);

    MvcResult result =
        mvc.perform(
                get("/attractions/" + peles + "/photo").header(HttpHeaders.AUTHORIZATION, bearer()))
            .andExpect(status().isOk())
            .andExpect(header().string("Content-Type", "image/webp"))
            .andExpect(header().string("Cache-Control", "max-age=86400, public"))
            .andExpect(header().exists("ETag"))
            .andReturn();

    assertThat(result.getResponse().getContentAsByteArray()).isEqualTo(PHOTO);
    String etag = result.getResponse().getHeader("ETag");
    assertThat(etag).doesNotContain(pelesPhotoKey);

    // The browser's copy is still good: 304 without reading the object.
    S3.resetRequests();
    mvc.perform(
            get("/attractions/" + peles + "/photo")
                .header(HttpHeaders.AUTHORIZATION, bearer())
                .header(HttpHeaders.IF_NONE_MATCH, etag))
        .andExpect(status().isNotModified());
    assertThat(S3.requests()).isZero();
  }

  @Test
  void theETagChangesWhenThePhotoIsReplaced() throws Exception {
    s3Serves(pelesPhotoKey, PHOTO);
    String before =
        mvc.perform(
                get("/attractions/" + peles + "/photo").header(HttpHeaders.AUTHORIZATION, bearer()))
            .andReturn()
            .getResponse()
            .getHeader("ETag");
    String urlBefore =
        JsonPath.<List<String>>read(
                body(getAttractions("")), "$.attractions[?(@.id == '" + peles + "')].photoUrl")
            .get(0);

    // The admin backend stores a replaced photo under a new key.
    String newKey = "attractions/" + UUID.randomUUID() + "/new.webp";
    InternalAttraction replaced =
        Fixtures.attraction(
            peles,
            StatusEnum.OPEN,
            Fixtures.PELES_LAT,
            Fixtures.PELES_LON,
            "Castelul Peleș",
            "Peleș Castle",
            newKey);
    adminServes(JSON.writeValueAsString(Fixtures.changes(43, replaced)));
    redis.delete(CatalogCache.freshKey(Language.RO));
    s3Serves(newKey, "other".getBytes(StandardCharsets.UTF_8));

    MvcResult after =
        mvc.perform(
                get("/attractions/" + peles + "/photo")
                    .header(HttpHeaders.AUTHORIZATION, bearer())
                    .header(HttpHeaders.IF_NONE_MATCH, before))
            .andExpect(status().isOk())
            .andReturn();
    assertThat(after.getResponse().getHeader("ETag")).isNotEqualTo(before);
    assertThat(after.getResponse().getContentAsString()).isEqualTo("other");
    String urlAfter = JsonPath.<String>read(body(getAttractions("")), "$.attractions[0].photoUrl");
    assertThat(urlAfter).isNotEqualTo(urlBefore);
  }

  @Test
  void answers404WithoutAPhotoOrAnAttractionOrAnObject() throws Exception {
    s3Serves("something/else.webp", PHOTO);

    // No photo key.
    mvc.perform(
            get("/attractions/" + monastery + "/photo").header(HttpHeaders.AUTHORIZATION, bearer()))
        .andExpect(status().isNotFound());
    // Unknown and removed attractions.
    mvc.perform(
            get("/attractions/" + UUID.randomUUID() + "/photo")
                .header(HttpHeaders.AUTHORIZATION, bearer()))
        .andExpect(status().isNotFound());
    mvc.perform(
            get("/attractions/" + removedOne + "/photo")
                .header(HttpHeaders.AUTHORIZATION, bearer()))
        .andExpect(status().isNotFound());
    // The catalogue has a key but the object is gone.
    mvc.perform(get("/attractions/" + peles + "/photo").header(HttpHeaders.AUTHORIZATION, bearer()))
        .andExpect(status().isNotFound());
  }

  @Test
  void answers503WhenTheObjectStorageFails() throws Exception {
    S3.answer(path -> Answer.status(500));

    mvc.perform(get("/attractions/" + peles + "/photo").header(HttpHeaders.AUTHORIZATION, bearer()))
        .andExpect(status().isServiceUnavailable())
        .andExpect(header().string("Content-Type", "application/problem+json"));
  }

  private static double haversineM(double lat1, double lon1, double lat2, double lon2) {
    double r = 6_371_008.8;
    double dLat = Math.toRadians(lat2 - lat1);
    double dLon = Math.toRadians(lon2 - lon1);
    double h =
        Math.sin(dLat / 2) * Math.sin(dLat / 2)
            + Math.cos(Math.toRadians(lat1))
                * Math.cos(Math.toRadians(lat2))
                * Math.sin(dLon / 2)
                * Math.sin(dLon / 2);
    return 2 * r * Math.asin(Math.sqrt(h));
  }
}
