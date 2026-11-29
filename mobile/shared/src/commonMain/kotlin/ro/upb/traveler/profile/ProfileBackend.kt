package ro.upb.traveler.profile

import ro.upb.traveler.api.ProfileRequest
import ro.upb.traveler.api.ProfileResult
import ro.upb.traveler.api.SaveProfileResult
import ro.upb.traveler.api.SendCodeResult
import ro.upb.traveler.api.TouristApi
import ro.upb.traveler.api.loadProfile
import ro.upb.traveler.api.saveProfile
import ro.upb.traveler.api.sendPhoneCode

/** The backend calls of the profile screens. The state holders use this, so that tests can replace the network. */
interface ProfileBackend {
    suspend fun sendCode(phone: String): SendCodeResult

    suspend fun save(profile: ProfileRequest): SaveProfileResult

    suspend fun load(): ProfileResult
}

/** The real calls, through [TouristApi]. Network errors are thrown as `NetworkException`, other statuses as `ApiException`. */
class TouristProfileBackend(private val api: TouristApi) : ProfileBackend {
    override suspend fun sendCode(phone: String) = api.sendPhoneCode(phone)

    override suspend fun save(profile: ProfileRequest) = api.saveProfile(profile)

    override suspend fun load() = api.loadProfile()
}
