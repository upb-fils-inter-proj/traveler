package ro.upb.traveler.push

// The default of MapPlatform. The Firebase registrar needs the application context and the Firebase library, so the
// application passes its own FcmPushRegistrar to MapPlatform(push = ...) when the app is built with a google-services.json
// (see androidApp and the README, "Push notifications").
actual fun createPushRegistrar(): PushRegistrar = NoPushRegistrar("android")
