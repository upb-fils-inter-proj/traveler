package ro.upb.traveler

import androidx.compose.ui.window.ComposeUIViewController

/** Called from SwiftUI (iosApp) to get the root view controller of the shared Compose UI. */
fun MainViewController() = ComposeUIViewController { App() }
