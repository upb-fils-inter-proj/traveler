package ro.upb.traveler.ui

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Place
import androidx.compose.material.icons.filled.ShoppingCart
import androidx.compose.material.icons.materialIcon
import androidx.compose.material.icons.materialPath
import androidx.compose.ui.graphics.vector.ImageVector
import ro.upb.traveler.navigation.TopLevelDestination

/** Ticket shape for the vouchers tab. */
private val TicketIcon: ImageVector =
    materialIcon(name = "Ticket") {
        materialPath {
            moveTo(2f, 6f)
            horizontalLineTo(22f)
            verticalLineTo(10f)
            curveTo(20.9f, 10f, 20f, 10.9f, 20f, 12f)
            curveTo(20f, 13.1f, 20.9f, 14f, 22f, 14f)
            verticalLineTo(18f)
            horizontalLineTo(2f)
            verticalLineTo(14f)
            curveTo(3.1f, 14f, 4f, 13.1f, 4f, 12f)
            curveTo(4f, 10.9f, 3.1f, 10f, 2f, 10f)
            close()
        }
    }

/** Camera shape for the floating scan button. */
val CameraIcon: ImageVector =
    materialIcon(name = "Camera") {
        materialPath {
            moveTo(9f, 3f)
            lineTo(7.2f, 5f)
            horizontalLineTo(4f)
            curveTo(2.9f, 5f, 2f, 5.9f, 2f, 7f)
            verticalLineTo(19f)
            curveTo(2f, 20.1f, 2.9f, 21f, 4f, 21f)
            horizontalLineTo(20f)
            curveTo(21.1f, 21f, 22f, 20.1f, 22f, 19f)
            verticalLineTo(7f)
            curveTo(22f, 5.9f, 21.1f, 5f, 20f, 5f)
            horizontalLineTo(16.8f)
            lineTo(15f, 3f)
            close()
            moveTo(12f, 18f)
            curveTo(9.2f, 18f, 7f, 15.8f, 7f, 13f)
            curveTo(7f, 10.2f, 9.2f, 8f, 12f, 8f)
            curveTo(14.8f, 8f, 17f, 10.2f, 17f, 13f)
            curveTo(17f, 15.8f, 14.8f, 18f, 12f, 18f)
            close()
            moveTo(12f, 9.8f)
            curveTo(10.3f, 9.8f, 8.8f, 11.3f, 8.8f, 13f)
            curveTo(8.8f, 14.7f, 10.3f, 16.2f, 12f, 16.2f)
            curveTo(13.7f, 16.2f, 15.2f, 14.7f, 15.2f, 13f)
            curveTo(15.2f, 11.3f, 13.7f, 9.8f, 12f, 9.8f)
            close()
        }
    }

val TopLevelDestination.icon: ImageVector
    get() =
        when (this) {
            TopLevelDestination.Map -> Icons.Filled.Place
            TopLevelDestination.Marketplace -> Icons.Filled.ShoppingCart
            TopLevelDestination.Vouchers -> TicketIcon
            TopLevelDestination.Profile -> Icons.Filled.Person
        }
