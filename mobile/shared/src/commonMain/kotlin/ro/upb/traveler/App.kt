package ro.upb.traveler

import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.ui.Modifier
import androidx.navigation.NavDestination.Companion.hierarchy
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import org.jetbrains.compose.resources.stringResource
import ro.upb.traveler.auth.AuthManager
import ro.upb.traveler.auth.AuthState
import ro.upb.traveler.navigation.COMPLETE_PROFILE_ROUTE
import ro.upb.traveler.navigation.SCAN_ROUTE
import ro.upb.traveler.navigation.TopLevelDestination
import ro.upb.traveler.ui.AccountDeletedScreen
import ro.upb.traveler.ui.CompleteProfileScreen
import ro.upb.traveler.ui.LoginScreen
import ro.upb.traveler.ui.MapScreen
import ro.upb.traveler.ui.MarketplaceScreen
import ro.upb.traveler.ui.ProfileScreen
import ro.upb.traveler.ui.ScanScreen
import ro.upb.traveler.ui.SplashScreen
import ro.upb.traveler.ui.VouchersScreen
import ro.upb.traveler.ui.icon

@Composable
fun App(auth: AuthManager) {
    MaterialTheme {
        LaunchedEffect(auth) { auth.start() }
        val state by auth.state.collectAsState()
        when (val current = state) {
            AuthState.Restoring -> SplashScreen()
            AuthState.SigningIn -> LoginScreen(signingIn = true, error = null, onSignIn = {})
            is AuthState.SignedOut -> {
                val cancelOffer by auth.cancelOffer.collectAsState()
                LoginScreen(
                    signingIn = false,
                    error = current.error,
                    onSignIn = auth::login,
                    cancelOffer = cancelOffer,
                    onCancelDeletion = auth::cancelDeletion,
                )
            }
            is AuthState.AccountDeleted -> AccountDeletedScreen(current.scheduledFor, onContinue = auth::finishDeletion)
            // The key starts a new navigation when the profile gets saved: the map opens and the back stack is empty.
            is AuthState.SignedIn -> key(current.session.profileComplete) {
                MainContent(
                    auth = auth,
                    startRoute = if (current.session.profileComplete) TopLevelDestination.start.route else COMPLETE_PROFILE_ROUTE,
                    signingOut = current.signingOut,
                )
            }
        }
    }
}

/** The app after the sign-in: the bottom bar and its screens, or the profile form for a new account. */
@Composable
private fun MainContent(auth: AuthManager, startRoute: String, signingOut: Boolean) {
    val navController = rememberNavController()
    val backStackEntry by navController.currentBackStackEntryAsState()
    val currentDestination = backStackEntry?.destination

    Scaffold(
        bottomBar = {
            // The scan screen and the profile form are full screen, without the bottom bar.
            if (currentDestination?.route != SCAN_ROUTE && currentDestination?.route != COMPLETE_PROFILE_ROUTE) {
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
            startDestination = startRoute,
            modifier = Modifier.padding(innerPadding),
        ) {
            composable(TopLevelDestination.Map.route) {
                MapScreen(onScanClick = { navController.navigate(SCAN_ROUTE) })
            }
            composable(TopLevelDestination.Marketplace.route) { MarketplaceScreen() }
            composable(TopLevelDestination.Vouchers.route) { VouchersScreen() }
            composable(TopLevelDestination.Profile.route) { ProfileScreen(model = auth.profileTab, privacy = auth.privacy, onSignOut = auth::logout, signingOut = signingOut) }
            composable(COMPLETE_PROFILE_ROUTE) { CompleteProfileScreen(auth.profileSetup) }
            composable(SCAN_ROUTE) { ScanScreen(onBack = { navController.popBackStack() }) }
        }
    }
}
