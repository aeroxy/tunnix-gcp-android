package wtf.oops.aero.tunnix.tunnel

import androidx.annotation.StringRes
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import wtf.oops.aero.tunnix.R
import wtf.oops.aero.tunnix.data.Routing

/** The steps of connecting, in order; the home screen shows them as a checklist. */
enum class Step { SIGN_IN, CLOUD_SHELL, SERVER, AUTHORIZE, CLIENT, VPN }

@StringRes
fun stepLabel(step: Step): Int = when (step) {
    Step.SIGN_IN -> R.string.step_sign_in
    Step.CLOUD_SHELL -> R.string.step_cloud_shell
    Step.SERVER -> R.string.step_server
    Step.AUTHORIZE -> R.string.step_authorize
    Step.CLIENT -> R.string.step_client
    Step.VPN -> R.string.step_vpn
}

sealed interface TunnelState {
    data object Off : TunnelState

    data class Connecting(val step: Step) : TunnelState

    data class Connected(val since: Long, val exitIp: String, val host: String) : TunnelState

    /** The VPN stays up (so nothing leaks around it) while the tunnel behind it is rebuilt. */
    data class Reconnecting(val reason: String, val attempt: Int) : TunnelState

    /**
     * With [blocking], the tunnel broke after the VPN was up and the VPN stays on: what was meant
     * for the tunnel is cut off rather than sent out directly, until a retry works or the user
     * disconnects. Without it, connecting failed before the VPN went up.
     */
    data class Failed(val problem: Problem, val message: String, val link: String? = null, val blocking: Boolean = false) : TunnelState
}

/** Why connecting failed, which decides what the app offers to do about it. */
enum class Problem(val retryable: Boolean) {
    NO_CREDENTIALS(false),
    CREDENTIALS_REJECTED(false),
    QUOTA_PROJECT(false),
    ACCOUNT_UNVERIFIED(false),
    SETTINGS(false),
    VPN(false),
    NETWORK(true),
    CLOUD_SHELL(true),
    SERVER_SETUP(true),
    TUNNEL(true),
    INTERNAL(false),
}

class TunnelException(
    val problem: Problem,
    message: String,
    val link: String? = null,
    cause: Throwable? = null,
) : Exception(message, cause)

/** Shared between the VPN service, which updates it, and the UI. */
object TunnelStatus {
    private val _state = MutableStateFlow<TunnelState>(TunnelState.Off)
    val state: StateFlow<TunnelState> = _state.asStateFlow()

    private val _applied = MutableStateFlow<Routing?>(null)

    /** The routing the running VPN was set up with, so the UI can offer to apply newer settings. */
    val applied: StateFlow<Routing?> = _applied.asStateFlow()

    fun set(state: TunnelState) {
        _state.value = state
    }

    fun setApplied(routing: Routing?) {
        _applied.value = routing
    }
}
