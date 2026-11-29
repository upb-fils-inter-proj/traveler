package ro.upb.traveler.admin.authentik;

/** A user of authentik. {@code pk} addresses the user in the API, {@code uuid} is the token sub. */
public record AuthentikUser(
    int pk, String uuid, String username, String name, String email, boolean active) {}
