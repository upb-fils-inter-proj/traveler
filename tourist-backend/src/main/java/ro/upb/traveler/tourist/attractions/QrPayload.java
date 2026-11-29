package ro.upb.traveler.tourist.attractions;

import java.util.UUID;

/** What a verified QR token says: the attraction and the QR version printed on the sign. */
record QrPayload(UUID attractionId, int qrVersion) {}
