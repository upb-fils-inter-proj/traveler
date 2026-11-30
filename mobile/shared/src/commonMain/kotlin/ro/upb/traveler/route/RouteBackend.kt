package ro.upb.traveler.route

import ro.upb.traveler.api.CurrentRoute
import ro.upb.traveler.api.RouteGeneration
import ro.upb.traveler.api.RouteRequestDto
import ro.upb.traveler.api.TouristApi

/** The route calls of the tourist backend, as [RouteController] uses them (a fake in the tests). */
interface RouteBackend {
    suspend fun generate(request: RouteRequestDto, lang: String): RouteGeneration

    suspend fun current(lang: String): CurrentRoute

    suspend fun dismiss()
}

class TouristRouteBackend(private val api: TouristApi) : RouteBackend {
    override suspend fun generate(request: RouteRequestDto, lang: String) = api.generateRoute(request, lang)

    override suspend fun current(lang: String) = api.currentRoute(lang)

    override suspend fun dismiss() = api.dismissRoute()
}

/** Where the active route is kept between runs of the app ([ro.upb.traveler.data.RouteStore], or a fake in the tests). */
interface RoutePersistence {
    fun save(userId: String, route: ActiveRoute)

    fun load(userId: String, nowMillis: Long): ActiveRoute?

    fun markClaimed(attractionId: String)

    fun clear()
}
