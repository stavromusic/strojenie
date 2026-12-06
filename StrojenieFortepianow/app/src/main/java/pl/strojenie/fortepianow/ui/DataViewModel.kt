package pl.strojenie.fortepianow.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import pl.strojenie.fortepianow.data.AppDatabase
import pl.strojenie.fortepianow.data.Client
import pl.strojenie.fortepianow.data.Instrument
import pl.strojenie.fortepianow.data.ScratchStore
import pl.strojenie.fortepianow.data.Visit

/** Instrument, na którym aktualnie pracuje stroiciel, wraz z jego klientem. */
data class ActiveInstrument(val client: Client, val instrument: Instrument)

class DataViewModel(app: Application) : AndroidViewModel(app) {

    private val db = AppDatabase.get(app)
    private val prefs = ScratchStore(app)

    private val _active = MutableStateFlow<ActiveInstrument?>(null)
    val active: StateFlow<ActiveInstrument?> = _active.asStateFlow()

    val clients: StateFlow<List<Client>> = db.clients().observeAll()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    init {
        // Po uruchomieniu wraca ostatnio używany instrument (jeśli nadal istnieje).
        viewModelScope.launch {
            val id = prefs.activeInstrumentId
            if (id > 0) {
                val instrument = db.instruments().get(id)
                val client = instrument?.let { db.clients().get(it.clientId) }
                if (instrument != null && client != null) _active.value = ActiveInstrument(client, instrument)
            }
        }
    }

    /* ---------- Aktywny instrument ---------- */

    fun activate(client: Client, instrument: Instrument) {
        _active.value = ActiveInstrument(client, instrument)
        prefs.activeInstrumentId = instrument.id
    }

    fun deactivate() {
        _active.value = null
        prefs.activeInstrumentId = 0L
    }

    /**
     * Tworzy (w razie potrzeby) klienta i instrument z bieżącymi danymi strojenia i od razu go aktywuje.
     * @param applyTuning nakłada na nowy instrument aktualne dane strojenia sesji
     */
    fun createAndActivate(
        existingClient: Client?, newClientName: String,
        make: String, model: String, serial: String,
        applyTuning: (Instrument) -> Instrument
    ) {
        viewModelScope.launch {
            val client = existingClient ?: Client(name = newClientName.trim()).let { c ->
                c.copy(id = db.clients().insert(c))
            }
            val draft = applyTuning(
                Instrument(clientId = client.id, make = make.trim(), model = model.trim(), serial = serial.trim())
            )
            val saved = draft.copy(id = db.instruments().insert(draft))
            activate(client, saved)
        }
    }

    /* ---------- Klienci ---------- */

    fun addClient(name: String, phone: String, address: String, notes: String) {
        viewModelScope.launch {
            db.clients().insert(Client(name = name.trim(), phone = phone.trim(), address = address.trim(), notes = notes.trim()))
        }
    }

    fun updateClient(c: Client) {
        viewModelScope.launch { db.clients().update(c) }
        val a = _active.value
        if (a != null && a.client.id == c.id) _active.value = a.copy(client = c)
    }

    fun deleteClient(c: Client) {
        viewModelScope.launch { db.clients().delete(c) }   // kasuje też instrumenty i wizyty (CASCADE)
        if (_active.value?.client?.id == c.id) deactivate()
    }

    /* ---------- Instrumenty ---------- */

    fun instrumentsFor(clientId: Long): Flow<List<Instrument>> =
        db.instruments().observeForClient(clientId)

    fun addInstrument(clientId: Long, make: String, model: String, serial: String) {
        viewModelScope.launch {
            db.instruments().insert(
                Instrument(clientId = clientId, make = make.trim(), model = model.trim(), serial = serial.trim())
            )
        }
    }

    fun deleteInstrument(i: Instrument) {
        viewModelScope.launch { db.instruments().delete(i) }
        if (_active.value?.instrument?.id == i.id) deactivate()
    }

    fun saveInstrument(i: Instrument) {
        viewModelScope.launch { db.instruments().update(i) }
        val a = _active.value
        if (a != null && a.instrument.id == i.id) _active.value = a.copy(instrument = i)
    }

    /* ---------- Wizyty ---------- */

    fun addVisit(instrumentId: Long, finalA4: Double, pitchRaise: Boolean, notes: String) {
        viewModelScope.launch {
            db.visits().insert(
                Visit(
                    instrumentId = instrumentId,
                    dateMillis = System.currentTimeMillis(),
                    finalA4 = finalA4,
                    pitchRaise = pitchRaise,
                    notes = notes.trim()
                )
            )
        }
    }

    fun deleteVisit(v: Visit) {
        viewModelScope.launch { db.visits().delete(v) }
    }

    fun visitsFor(instrumentId: Long): Flow<List<Visit>> =
        db.visits().observeForInstrument(instrumentId)

    suspend fun lastVisit(instrumentId: Long): Long? = db.visits().lastVisitMillis(instrumentId)
}
