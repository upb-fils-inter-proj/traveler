package ro.upb.traveler.tourist.sms;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * {@code traveler.sms.provider} (env {@code TRAVELER_SMS_PROVIDER}): which provider sends codes.
 */
@ConfigurationProperties(prefix = "traveler.sms")
public record SmsProperties(String provider) {}
