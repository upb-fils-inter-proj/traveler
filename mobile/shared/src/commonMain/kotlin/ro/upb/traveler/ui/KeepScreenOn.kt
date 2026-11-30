package ro.upb.traveler.ui

import androidx.compose.runtime.Composable

/** Keeps the screen from turning off while this is in the composition (the QR code is shown to the store staff). */
@Composable
expect fun KeepScreenOn()
