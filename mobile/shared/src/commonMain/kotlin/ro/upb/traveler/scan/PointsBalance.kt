package ro.upb.traveler.scan

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * The points balance of the signed-in user, as the last check-in saw it. It is null until the first claim of this
 * run: the balance is not loaded from the backend yet (the profile screen does that). The profile tab can show
 * this value as soon as it has it.
 */
class PointsBalance {
    private val mutable = MutableStateFlow<Int?>(null)
    val balance: StateFlow<Int?> = mutable.asStateFlow()

    fun update(balance: Int) {
        mutable.value = balance
    }
}
