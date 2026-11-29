package ro.upb.traveler

import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.navigation.NavDestination.Companion.hierarchy
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import org.jetbrains.compose.resources.stringResource
import ro.upb.traveler.navigation.SCAN_ROUTE
import ro.upb.traveler.navigation.TopLevelDestination
import ro.upb.traveler.ui.MapScreen
import ro.upb.traveler.ui.MarketplaceScreen
import ro.upb.traveler.ui.ProfileScreen
import ro.upb.traveler.ui.ScanScreen
import ro.upb.traveler.ui.VouchersScreen
import ro.upb.traveler.ui.icon

@Composable
fun App() {
    MaterialTheme {
        val navController = rememberNavController()
        val backStackEntry by navController.currentBackStackEntryAsState()
        val currentDestination = backStackEntry?.destination

        Scaffold(
            bottomBar = {
                // The scan screen is full screen, without the bottom bar.
                if (currentDestination?.route != SCAN_ROUTE) {
                    NavigationBar {
                        TopLevelDestination.entries.forEach { destination ->
                            val label = stringResource(destination.label)
                            NavigationBarItem(
                                selected = currentDestination?.hierarchy?.any { it.route == destination.route } == true,
                                onClick = {
                                    navController.navigate(destination.route) {
                                        popUpTo(navController.graph.findStartDestination().id) { saveState = true }
                                        launchSingleTop = true
                                        restoreState = true
                                    }
                                },
                                icon = { Icon(imageVector = destination.icon, contentDescription = label) },
                                label = { Text(label) },
                            )
                        }
                    }
                }
            },
        ) { innerPadding ->
            NavHost(
                navController = navController,
                startDestination = TopLevelDestination.start.route,
                modifier = Modifier.padding(innerPadding),
            ) {
                composable(TopLevelDestination.Map.route) {
                    MapScreen(onScanClick = { navController.navigate(SCAN_ROUTE) })
                }
                composable(TopLevelDestination.Marketplace.route) { MarketplaceScreen() }
                composable(TopLevelDestination.Vouchers.route) { VouchersScreen() }
                composable(TopLevelDestination.Profile.route) { ProfileScreen() }
                composable(SCAN_ROUTE) { ScanScreen(onBack = { navController.popBackStack() }) }
            }
        }
    }
}
