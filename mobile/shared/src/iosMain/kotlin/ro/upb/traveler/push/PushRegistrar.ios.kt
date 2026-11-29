package ro.upb.traveler.push

// TODO(apns): replace with the APNs registrar once the owner has an Apple push key. It registers with
// UIApplication.registerForRemoteNotifications, and the app delegate passes the device token to onToken (hex string).
// Steps are in the README, "Push notifications".
actual fun createPushRegistrar(): PushRegistrar = NoPushRegistrar("ios")
