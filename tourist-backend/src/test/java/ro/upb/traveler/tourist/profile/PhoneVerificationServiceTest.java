package ro.upb.traveler.tourist.profile;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;
import org.springframework.http.HttpStatus;
import ro.upb.traveler.tourist.ratelimit.RedisRateLimiter;
import ro.upb.traveler.tourist.ratelimit.RedisRateLimiter.Decision;
import ro.upb.traveler.tourist.sms.SmsVerificationClient;

class PhoneVerificationServiceTest {

  private static final UUID USER = UUID.randomUUID();
  private static final String PHONE = "+40721234567";
  private static final Decision ALLOWED = new Decision(true, 0);

  private final ProfileRepository profiles = mock(ProfileRepository.class);
  private final SmsVerificationClient sms = mock(SmsVerificationClient.class);
  private final RedisRateLimiter limiter = mock(RedisRateLimiter.class);
  private final PhoneVerificationService service =
      new PhoneVerificationService(profiles, sms, limiter);

  private void allowEverything() {
    given(limiter.tryAcquire(any(), anyInt(), any())).willReturn(ALLOWED);
  }

  private static int anyInt() {
    return org.mockito.ArgumentMatchers.anyInt();
  }

  @Test
  void sendsTheCodeToTheNormalisedNumber() {
    allowEverything();

    service.sendCode(USER, "0721 234 567");

    verify(sms).sendCode(PHONE);
  }

  @Test
  void limitsAreFivePerPhoneAndTenPerUserPerHour() {
    allowEverything();

    service.sendCode(USER, PHONE);

    verify(limiter).tryAcquire("rl:otp-phone:" + PHONE, 5, java.time.Duration.ofHours(1));
    verify(limiter).tryAcquire("rl:otp-user:" + USER, 10, java.time.Duration.ofHours(1));
  }

  @Test
  void anInvalidNumberIs400AndUsesNoLimitAndSendsNothing() {
    assertThatThrownBy(() -> service.sendCode(USER, "12345"))
        .isInstanceOfSatisfying(
            ApiException.class, e -> assertThat(e.status()).isEqualTo(HttpStatus.BAD_REQUEST));
    verifyNoInteractions(limiter, sms);
  }

  @Test
  void aNumberOfAnotherAccountIs409AndNoCodeIsSent() {
    allowEverything();
    given(profiles.findUserIdByPhone(PHONE)).willReturn(Optional.of(UUID.randomUUID()));

    assertThatThrownBy(() -> service.sendCode(USER, PHONE))
        .isInstanceOfSatisfying(
            ApiException.class,
            e -> {
              assertThat(e.status()).isEqualTo(HttpStatus.CONFLICT);
              assertThat(e.code()).isEqualTo("PHONE_ALREADY_USED");
            });
    verify(sms, never()).sendCode(any());
    // The attempt counts for the account but not for the number.
    verify(limiter, never()).tryAcquire(eq("rl:otp-phone:" + PHONE), anyInt(), any());
  }

  @Test
  void theOwnNumberOfTheAccountCanBeVerifiedAgain() {
    allowEverything();
    given(profiles.findUserIdByPhone(PHONE)).willReturn(Optional.of(USER));

    service.sendCode(USER, PHONE);

    verify(sms).sendCode(PHONE);
  }

  @Test
  void theUserLimitIs429WithRetryAfterAndStopsBeforeAnyLookup() {
    given(limiter.tryAcquire(eq("rl:otp-user:" + USER), anyInt(), any()))
        .willReturn(new Decision(false, 900));

    assertThatThrownBy(() -> service.sendCode(USER, PHONE))
        .isInstanceOfSatisfying(
            ApiException.class,
            e -> {
              assertThat(e.status()).isEqualTo(HttpStatus.TOO_MANY_REQUESTS);
              assertThat(e.retryAfterSeconds()).isEqualTo(900);
            });
    verifyNoInteractions(profiles, sms);
  }

  @Test
  void thePhoneLimitIs429WithRetryAfterAndSendsNothing() {
    given(limiter.tryAcquire(eq("rl:otp-user:" + USER), anyInt(), any())).willReturn(ALLOWED);
    given(limiter.tryAcquire(eq("rl:otp-phone:" + PHONE), anyInt(), any()))
        .willReturn(new Decision(false, 120));

    assertThatThrownBy(() -> service.sendCode(USER, PHONE))
        .isInstanceOfSatisfying(
            ApiException.class,
            e -> {
              assertThat(e.status()).isEqualTo(HttpStatus.TOO_MANY_REQUESTS);
              assertThat(e.retryAfterSeconds()).isEqualTo(120);
            });
    verify(sms, never()).sendCode(any());
  }

  @Test
  void theCodeIsSentOnlyAfterTheChecks() {
    allowEverything();

    service.sendCode(USER, PHONE);

    InOrder order = inOrder(limiter, profiles, sms);
    order.verify(limiter).tryAcquire(eq("rl:otp-user:" + USER), anyInt(), any());
    order.verify(profiles).findUserIdByPhone(PHONE);
    order.verify(limiter).tryAcquire(eq("rl:otp-phone:" + PHONE), anyInt(), any());
    order.verify(sms).sendCode(PHONE);
  }
}
