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
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import androidx.navigation.NavDestination.Companion.hierarchy
import androidx.savedstate.read
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import org.jetbrains.compose.resources.stringResource
import ro.upb.traveler.auth.AuthManager
import ro.upb.traveler.auth.AuthState
import ro.upb.traveler.market.MarketModule
import ro.upb.traveler.market.TouristMarketBackend
import ro.upb.traveler.market.VOUCHER_ID_ARG
import ro.upb.traveler.market.VOUCHER_ROUTE_PATTERN
import ro.upb.traveler.market.voucherRoute
import ro.upb.traveler.navigation.COMPLETE_PROFILE_ROUTE
import ro.upb.traveler.map.MapModule
import ro.upb.traveler.map.MapPlatform
import ro.upb.traveler.map.apiLanguage
import ro.upb.traveler.map.toMapAttraction
import ro.upb.traveler.navigation.SCAN_ATTRACTION_ARG
import ro.upb.traveler.navigation.SCAN_ROUTE
import ro.upb.traveler.navigation.SCAN_ROUTE_PATTERN
import ro.upb.traveler.navigation.TopLevelDestination
import ro.upb.traveler.navigation.scanRoute
import ro.upb.traveler.ui.AccountDeletedScreen
import ro.upb.traveler.ui.CompleteProfileScreen
import ro.upb.traveler.ui.LoginScreen
import ro.upb.traveler.ui.MapScreen
import ro.upb.traveler.ui.MarketplaceScreen
import ro.upb.traveler.ui.ProfileScreen
import ro.upb.traveler.ui.ScanScreen
import ro.upb.traveler.ui.SplashScreen
import ro.upb.traveler.ui.VoucherScreen
import ro.upb.traveler.ui.VouchersScreen
import ro.upb.traveler.ui.icon

@Composable
fun App(auth: AuthManager, map: MapPlatform) {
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
                val scope = rememberCoroutineScope()
                val module = remember(current.session.userId) { MapModule(auth.api, map, current.session.userId, scope) }
                // The claims of this user must not stay on the phone for the next one: the cache is cleared when the
                // user leaves (sign-out, expired session, deleted account), but not when the activity is recreated.
                DisposableEffect(module) {
                    onDispose {
                        val now = auth.state.value
                        if (now !is AuthState.SignedIn || now.signingOut) module.cache.clear()
                    }
                }
                MainContent(
                    auth = auth,
                    startRoute = if (current.session.profileComplete) TopLevelDestination.start.route else COMPLETE_PROFILE_ROUTE,
                    signingOut = current.signingOut,
                    map = module,
                    market = remember(current.session.userId) {
                        MarketModule.forUser(current.session.userId) { MarketModule(TouristMarketBackend(auth.api)) }
                    },
                )
            }
        }
    }
}

/** The app after the sign-in: the bottom bar and its screens, or the profile form for a new account. */
@Composable
private fun MainContent(auth: AuthManager, startRoute: String, signingOut: Boolean, map: MapModule, market: MarketModule) {
    val navController = rememberNavController()
    val backStackEntry by navController.currentBackStackEntryAsState()
    val currentDestination = backStackEntry?.destination

    // The position is tracked while the app is in the foreground, on every tab (not only the map), and stops in the
    // background to save the battery (FR-07). It starts again when the app comes back.
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(map, lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) { map.runLocation() }
    }

    Scaffold(
        bottomBar = {
            // The scan screen and the profile form are full screen, without the bottom bar.
            if (currentDestination?.route?.startsWith(SCAN_ROUTE) != true && currentDestination?.route != COMPLETE_PROFILE_ROUTE) {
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
                MapScreen(
                    module = map,
                    onCheckIn = { attractionId -> navController.navigate(scanRoute(attractionId)) },
                    onScanClick = { navController.navigate(scanRoute()) },
                )
            }
            composable(TopLevelDestination.Marketplace.route) {
                MarketplaceScreen(market, onVoucherIssued = { navController.navigate(voucherRoute(it)) })
            }
            composable(TopLevelDestination.Vouchers.route) {
                VouchersScreen(market, onOpenVoucher = { navController.navigate(voucherRoute(it)) })
            }
            composable(
                route = VOUCHER_ROUTE_PATTERN,
                arguments = listOf(navArgument(VOUCHER_ID_ARG) { type = NavType.StringType }),
            ) { entry ->
                val id = entry.arguments?.read { getString(VOUCHER_ID_ARG) }.orEmpty()
                VoucherScreen(market, id, onBack = { navController.popBackStack() })
            }
            composable(TopLevelDestination.Profile.route) {
                ProfileScreen(model = auth.profileTab, privacy = auth.privacy, onSignOut = auth::logout, signingOut = signingOut)
            }
            composable(COMPLETE_PROFILE_ROUTE) { CompleteProfileScreen(auth.profileSetup) }
            composable(
                route = SCAN_ROUTE_PATTERN,
                arguments = listOf(
                    navArgument(SCAN_ATTRACTION_ARG) {
                        type = NavType.StringType
                        nullable = true
                        defaultValue = null
                    },
                ),
            ) { entry ->
                // The check-in shortcut preselects an attraction. The scan itself comes with US-06.
                val name = entry.arguments?.read { getStringOrNull(SCAN_ATTRACTION_ARG) }?.let { id ->
                    map.cache.attractions().firstOrNull { it.id == id }?.toMapAttraction(apiLanguage())?.name
                }
                ScanScreen(onBack = { navController.popBackStack() }, attractionName = name)
            }
        }
    }
}
