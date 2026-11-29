package ro.upb.traveler

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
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
import ro.upb.traveler.alerts.PushDispatcher
import ro.upb.traveler.auth.AuthManager
import ro.upb.traveler.auth.AuthState
import ro.upb.traveler.navigation.COMPLETE_PROFILE_ROUTE
import ro.upb.traveler.map.MapModule
import ro.upb.traveler.map.MapPlatform
import ro.upb.traveler.navigation.SCAN_ATTRACTION_ARG
import ro.upb.traveler.navigation.SCAN_ROUTE
import ro.upb.traveler.navigation.SCAN_ROUTE_PATTERN
import ro.upb.traveler.navigation.TopLevelDestination
import ro.upb.traveler.navigation.scanRoute
import ro.upb.traveler.ui.CompleteProfileScreen
import ro.upb.traveler.features.FeatureKey
import ro.upb.traveler.ui.DangerAlertBanners
import ro.upb.traveler.ui.FeatureBanner
import ro.upb.traveler.ui.FeatureGate
import ro.upb.traveler.ui.FeatureUnavailable
import ro.upb.traveler.ui.LocalFeatureFlags
import ro.upb.traveler.ui.LoginScreen
import ro.upb.traveler.ui.MapScreen
import ro.upb.traveler.ui.MarketplaceScreen
import ro.upb.traveler.ui.ProfileScreen
import ro.upb.traveler.ui.ScanScreen
import ro.upb.traveler.ui.SplashScreen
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
            is AuthState.SignedOut -> LoginScreen(signingIn = false, error = current.error, onSignIn = auth::login)
            is AuthState.SignedIn -> {
                val scope = rememberCoroutineScope()
                val module = remember(current.session.userId) { MapModule(auth.api, map, current.session.userId, scope) }
                MainContent(
                    startRoute = if (current.session.profileComplete) TopLevelDestination.start.route else COMPLETE_PROFILE_ROUTE,
                    signingOut = current.signingOut,
                    // The claims of this user must not stay on the phone for the next one.
                    onSignOut = {
                        module.cache.clear()
                        module.routes.clear()
                        module.clearAlerts()
                        // The push token is deleted first, while the session still exists.
                        auth.logout(beforeSignOut = module.pushTokens::unregister)
                    },
                    map = module,
                )
            }
        }
    }
}

/** The app after the sign-in: the bottom bar and its screens, or the profile form for a new account. */
@Composable
private fun MainContent(startRoute: String, signingOut: Boolean, onSignOut: () -> Unit, map: MapModule) {
    CompositionLocalProvider(LocalFeatureFlags provides map.features) {
        MainScaffold(startRoute, signingOut, onSignOut, map)
    }
}

@Composable
private fun MainScaffold(startRoute: String, signingOut: Boolean, onSignOut: () -> Unit, map: MapModule) {
    val navController = rememberNavController()
    val backStackEntry by navController.currentBackStackEntryAsState()
    val currentDestination = backStackEntry?.destination

    // Danger alerts and the push token: foreground only. The poll itself runs only while a route is active.
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(map, lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            map.pushTokens.start()
            try {
                map.alertPoller.run()
            } finally {
                map.pushTokens.stop()
            }
        }
    }
    // The feature flags: read at once and then every minute, in the foreground only.
    LaunchedEffect(map, lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) { map.features.run() }
    }
    // Push messages (when a provider is on) are handled like polled alerts.
    val scope = rememberCoroutineScope()
    DisposableEffect(map) {
        PushDispatcher.attach(map.pushHandler, scope)
        onDispose { PushDispatcher.detach(map.pushHandler) }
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
        Column(modifier = Modifier.padding(innerPadding)) {
            // The banner of the features of this screen that are off (check-in and routes on the map, and so on).
            FeatureBanner(keys = bannerKeysFor(currentDestination?.route))
            Box(modifier = Modifier.weight(1f)) {
                NavHost(
                    navController = navController,
                    startDestination = startRoute,
                    modifier = Modifier.fillMaxSize(),
                ) {
                    composable(TopLevelDestination.Map.route) {
                        MapScreen(
                            module = map,
                            onCheckIn = { attractionId -> navController.navigate(scanRoute(attractionId)) },
                            onScanClick = { navController.navigate(scanRoute()) },
                        )
                    }
                    composable(TopLevelDestination.Marketplace.route) { FeatureGate(FeatureKey.Marketplace) { MarketplaceScreen() } }
                    composable(TopLevelDestination.Vouchers.route) { FeatureGate(FeatureKey.Vouchers) { VouchersScreen() } }
                    composable(TopLevelDestination.Profile.route) { ProfileScreen(onSignOut = onSignOut, signingOut = signingOut) }
                    composable(COMPLETE_PROFILE_ROUTE) { CompleteProfileScreen() }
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
                        // The check-in shortcut preselects an attraction: it is only a hint, the scanned code decides.
                        val preselected = entry.arguments?.read { getStringOrNull(SCAN_ATTRACTION_ARG) }
                        val back = { navController.popBackStack(); Unit }
                        FeatureGate(
                            key = FeatureKey.Checkin,
                            unavailable = { reason -> FeatureUnavailable(reason, onBack = back) },
                        ) {
                            ScanScreen(module = map, preselectedId = preselected, onBack = back)
                        }
                    }
                }
                DangerAlertBanners(center = map.alerts, modifier = Modifier.align(Alignment.TopCenter))
            }
        }
    }
}

/** The features whose banner shows on the screen with this route: the map has the check-in and the routes, the scan screen the check-in. */
internal fun bannerKeysFor(route: String?): List<FeatureKey> = when {
    route == null -> emptyList()
    route.startsWith(SCAN_ROUTE) -> listOf(FeatureKey.Checkin)
    route == TopLevelDestination.Map.route -> listOf(FeatureKey.Checkin, FeatureKey.Routes)
    route == TopLevelDestination.Profile.route -> listOf(FeatureKey.Profile)
    else -> emptyList()
}

