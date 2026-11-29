package ro.upb.traveler.tourist.internal;

import org.springframework.web.bind.annotation.RestController;
import ro.upb.traveler.tourist.internalapi.AttractionsApi;

/**
 * Operations of AttractionsApi in api/tourist-internal-api.yaml (US-09: danger flags). Nothing is
 * overridden yet, so every operation answers 501 until the story implements it: override its method
 * here.
 */
@RestController
public class AttractionsInternalController implements AttractionsApi {}
