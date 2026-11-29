package ro.upb.traveler.push

// TODO(fcm): replace with the Firebase Cloud Messaging registrar once the owner adds a Firebase project. Steps are in
// the README, "Push notifications". The registrar needs the application context, so the application will pass its own
// instance to MapPlatform(push = ...) instead of relying on this default.
actual fun createPushRegistrar(): PushRegistrar = NoPushRegistrar("android")
