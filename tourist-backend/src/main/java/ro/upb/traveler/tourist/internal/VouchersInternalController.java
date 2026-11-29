package ro.upb.traveler.tourist.internal;

import org.springframework.web.bind.annotation.RestController;
import ro.upb.traveler.tourist.internalapi.VouchersApi;

/**
 * Operations of VouchersApi in api/tourist-internal-api.yaml (US-08: voucher redemption). Nothing
 * is overridden yet, so every operation answers 501 until the story implements it: override its
 * method here.
 */
@RestController
public class VouchersInternalController implements VouchersApi {}
