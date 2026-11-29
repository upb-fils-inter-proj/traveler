package ro.upb.traveler.tourist.internal;

import org.springframework.web.bind.annotation.RestController;
import ro.upb.traveler.tourist.internalapi.AppUsersApi;

/**
 * Operations of AppUsersApi in api/tourist-internal-api.yaml (US-10: tourist accounts). Nothing is
 * overridden yet, so every operation answers 501 until the story implements it: override its method
 * here.
 */
@RestController
public class AppUsersInternalController implements AppUsersApi {}
