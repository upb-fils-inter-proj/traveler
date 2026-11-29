package ro.upb.traveler.profile

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import ro.upb.traveler.api.NetworkException
import ro.upb.traveler.api.ProfileDto
import ro.upb.traveler.api.ProfileResult
import ro.upb.traveler.api.TouristApi
import ro.upb.traveler.api.loadProfile

/** What the Profile tab shows. */
sealed interface ProfileTabState {
    data object Loading : ProfileTabState

    data class Loaded(val profile: ProfileDto) : ProfileTabState

    /** 404: no profile yet. */
    data object NotFound : ProfileTabState

    data object NoInternet : ProfileTabState

    data object Error : ProfileTabState
}

/** Loads `GET /me/profile` for the Profile tab. [load] is called each time the tab opens. */
class ProfileTabModel(private val api: TouristApi, private val scope: CoroutineScope) {
    private val mutableState = MutableStateFlow<ProfileTabState>(ProfileTabState.Loading)
    val state: StateFlow<ProfileTabState> = mutableState.asStateFlow()

    fun load() {
        // The data shown stays while a refresh runs; only the first load shows the progress.
        if (mutableState.value !is ProfileTabState.Loaded) mutableState.value = ProfileTabState.Loading
        scope.launch {
            mutableState.value = try {
                when (val result = api.loadProfile()) {
                    is ProfileResult.Found -> ProfileTabState.Loaded(result.profile)
                    ProfileResult.NotFound -> ProfileTabState.NotFound
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: NetworkException) {
                if (mutableState.value is ProfileTabState.Loaded) mutableState.value else ProfileTabState.NoInternet
            } catch (e: Exception) {
                if (mutableState.value is ProfileTabState.Loaded) mutableState.value else ProfileTabState.Error
            }
        }
    }

    fun reset() {
        mutableState.value = ProfileTabState.Loading
    }
}
