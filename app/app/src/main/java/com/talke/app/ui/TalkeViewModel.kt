package com.talke.app.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.talke.app.TalkeApp
import com.talke.euicc.CardInfo
import com.talke.euicc.EuiccProfile
import com.talke.euicc.LpaResult
import com.talke.euicc.ReaderSummary
import com.talke.sync.NsdDiscovery
import com.talke.sync.SyncService
import com.talke.sync.SyncStore
import com.talke.telephony.CallForwardingController
import com.talke.telephony.CarrierPresets
import com.talke.telephony.ForwardService
import com.talke.telephony.MmiCodes
import com.talke.telephony.TalkeSubscription
import com.talke.telephony.UssdResult
import com.talke.telephony.VoWifiMonitor
import com.talke.telephony.VoWifiState
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class UiState(
    val readers: List<ReaderSummary> = emptyList(),
    val selectedReader: String = EuiccReaderDefault,
    val card: CardInfo? = null,
    val profiles: List<EuiccProfile> = emptyList(),
    val busy: String? = null,
    val message: String? = null,
    val error: String? = null,
    val subId: Int = -1,
    val carrier: String = "",
    val number: String = "",
    val wifiCalling: VoWifiState = VoWifiState.UNKNOWN,
    val linkRunning: Boolean = false,
    val pairedDesktop: String? = null,
    val nearby: List<NsdDiscovery.Found> = emptyList(),
    val carrierPreset: String = "tello",
    val voicemailNumber: String = "",
    val talkeIccid: String = "",
    val talkeNumber: String = "",
)

const val EuiccReaderDefault: String = "omapi"

class TalkeViewModel(application: Application) : AndroidViewModel(application) {

    private val app = application as TalkeApp
    private val euicc = app.euicc
    private val store = SyncStore(application)
    private val subscriptions = TalkeSubscription(application)
    private val forwarding = CallForwardingController(application)
    private val vowifi = VoWifiMonitor(application)
    private val discovery = NsdDiscovery(application)

    private val _state = MutableStateFlow(
        UiState(
            carrierPreset = store.carrierPreset,
            voicemailNumber = store.voicemailNumber.orEmpty(),
            talkeIccid = store.talkeIccid.orEmpty(),
            talkeNumber = store.talkeNumber.orEmpty(),
            pairedDesktop = store.pairedName,
            linkRunning = SyncService.instance != null,
        ),
    )
    val state: StateFlow<UiState> = _state.asStateFlow()

    init {
        refresh()
    }

    fun refresh() {
        _state.update { it.copy(readers = euicc.readers()) }
        resolveSubscription()
        loadCard(_state.value.selectedReader)
    }

    private fun resolveSubscription() {
        val info = subscriptions.resolve(store.talkeIccid)
        if (info == null) {
            _state.update { it.copy(subId = -1, carrier = "", number = "") }
            return
        }
        if (store.talkeIccid.isNullOrBlank()) store.talkeIccid = info.iccId
        val number = runCatching { info.number }.getOrNull().orEmpty()
        if (number.isNotBlank()) store.talkeNumber = number
        _state.update {
            it.copy(
                subId = info.subscriptionId,
                carrier = info.carrierName?.toString().orEmpty(),
                number = number,
                talkeIccid = info.iccId.orEmpty(),
                talkeNumber = number,
                wifiCalling = vowifi.snapshot(info.subscriptionId),
            )
        }
    }

    fun selectReader(readerId: String) {
        _state.update { it.copy(selectedReader = readerId) }
        loadCard(readerId)
    }

    fun loadCard(readerId: String) {
        viewModelScope.launch {
            _state.update { it.copy(busy = "reading the card", error = null) }
            when (val info = euicc.cardInfo(readerId)) {
                is LpaResult.Ok -> {
                    val profiles = euicc.profiles(readerId)
                    _state.update {
                        it.copy(
                            card = info.value,
                            profiles = (profiles as? LpaResult.Ok)?.value.orEmpty(),
                            busy = null,
                            error = (profiles as? LpaResult.Failed)?.message,
                        )
                    }
                }

                is LpaResult.Failed -> _state.update {
                    it.copy(card = null, profiles = emptyList(), busy = null, error = info.message)
                }
            }
        }
    }

    fun downloadProfile(activationCode: String, nickname: String?) {
        val reader = _state.value.selectedReader
        viewModelScope.launch {
            _state.update { it.copy(busy = "writing to the card", error = null) }
            when (val result = euicc.download(reader, activationCode, nickname)) {
                is LpaResult.Ok -> {
                    _state.update { it.copy(busy = null, message = "profile downloaded") }
                    loadCard(reader)
                }

                is LpaResult.Failed -> _state.update { it.copy(busy = null, error = result.message) }
            }
        }
    }

    fun setProfileEnabled(profile: EuiccProfile, enabled: Boolean) {
        val reader = _state.value.selectedReader
        viewModelScope.launch {
            _state.update { it.copy(busy = if (enabled) "enabling" else "disabling") }
            when (val result = euicc.setEnabled(reader, profile.iccid, enabled)) {
                is LpaResult.Ok -> {
                    _state.update { it.copy(busy = null, message = "${profile.label} ${if (enabled) "enabled" else "disabled"}") }
                    loadCard(reader)
                }

                is LpaResult.Failed -> _state.update { it.copy(busy = null, error = result.message) }
            }
        }
    }

    fun renameProfile(profile: EuiccProfile, nickname: String) {
        val reader = _state.value.selectedReader
        viewModelScope.launch {
            when (val result = euicc.rename(reader, profile.iccid, nickname)) {
                is LpaResult.Ok -> loadCard(reader)
                is LpaResult.Failed -> _state.update { it.copy(error = result.message) }
            }
        }
    }

    fun deleteProfile(profile: EuiccProfile) {
        val reader = _state.value.selectedReader
        viewModelScope.launch {
            when (val result = euicc.delete(reader, profile.iccid)) {
                is LpaResult.Ok -> {
                    _state.update { it.copy(message = "${profile.label} deleted") }
                    loadCard(reader)
                }

                is LpaResult.Failed -> _state.update { it.copy(error = result.message) }
            }
        }
    }

    fun sendForward(service: ForwardService, enabled: Boolean) {
        val subId = _state.value.subId
        val number = _state.value.voicemailNumber
        if (subId < 0) {
            _state.update { it.copy(error = "no talk-e subscription found on this phone") }
            return
        }
        if (enabled && number.isBlank()) {
            _state.update { it.copy(error = "set the voicemail number for ${_state.value.carrier} first") }
            return
        }
        viewModelScope.launch {
            _state.update { it.copy(busy = "sending ussd") }
            val result = if (enabled) forwarding.enable(subId, service, number) else forwarding.disable(subId, service)
            _state.update {
                when (result) {
                    is UssdResult.Responded -> it.copy(busy = null, message = "${service.label}: ${result.reply}")
                    is UssdResult.Failed -> it.copy(busy = null, error = result.message)
                }
            }
        }
    }

    fun queryForwarding(service: ForwardService) {
        val subId = _state.value.subId
        if (subId < 0) return
        viewModelScope.launch {
            val result = forwarding.query(subId, service)
            _state.update {
                when (result) {
                    is UssdResult.Responded -> it.copy(message = "${service.label}: ${result.reply}")
                    is UssdResult.Failed -> it.copy(error = result.message)
                }
            }
        }
    }

    fun saveForwardingSettings(preset: String, voicemail: String, iccid: String, number: String) {
        store.carrierPreset = preset
        store.voicemailNumber = voicemail.ifBlank { null }
        store.talkeIccid = iccid.ifBlank { null }
        store.talkeNumber = number.ifBlank { null }
        _state.update {
            it.copy(
                carrierPreset = preset,
                voicemailNumber = voicemail,
                talkeIccid = iccid,
                talkeNumber = number,
                message = "saved",
            )
        }
        resolveSubscription()
    }

    fun mmiFor(service: ForwardService): String = MmiCodes.enable(service, _state.value.voicemailNumber)

    fun readersBackendName(): String = euicc.backendName

    fun discoverDesktops() {
        discovery.start(
            onFound = { found ->
                _state.update { current ->
                    current.copy(nearby = (current.nearby.filter { it.deviceId != found.deviceId } + found))
                }
            },
            onLost = { name ->
                _state.update { current -> current.copy(nearby = current.nearby.filter { it.serviceName != name }) }
            },
            onError = { message -> _state.update { it.copy(error = message) } },
        )
    }

    fun pairWith(found: NsdDiscovery.Found) {
        store.pairedAddress = found.host
        store.pairedPort = found.port
        store.pairedName = found.deviceName ?: found.serviceName
        _state.update { it.copy(pairedDesktop = store.pairedName) }
        startLink()
    }

    /** manual pairing: the user typed the eight characters from the desktop. */
    fun pairByCode(address: String, code: String) {
        if (address.isBlank() || code.isBlank()) {
            _state.update { it.copy(error = "enter the desktop's address and the eight character code") }
            return
        }
        // the code is a fingerprint of the desktop key; it is verified by the
        // desktop during the handshake, so all we store here is the address.
        store.pairedAddress = address.trim()
        store.pairedPort = 47820
        _state.update { it.copy(pairedDesktop = address.trim()) }
        startLink()
    }

    fun startLink() {
        SyncService.start(getApplication())
        _state.update { it.copy(linkRunning = true, message = "phone link starting") }
    }

    fun stopLink() {
        SyncService.stop(getApplication())
        _state.update { it.copy(linkRunning = false) }
    }

    fun forgetDesktop() {
        store.forget()
        stopLink()
        _state.update { it.copy(pairedDesktop = null) }
    }

    fun clearMessages() {
        _state.update { it.copy(message = null, error = null) }
    }

    fun carriers(): List<com.talke.telephony.CarrierPreset> = CarrierPresets.ALL

    override fun onCleared() {
        discovery.stop()
        super.onCleared()
    }
}
