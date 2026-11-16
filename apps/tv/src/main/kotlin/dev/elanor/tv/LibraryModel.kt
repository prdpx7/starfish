package dev.elanor.tv

import android.app.Application
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider

/** Android's lifecycle creates this adapter; all state and commands are implemented in commonMain. */
class LibraryModel(
    runtime: dev.elanor.core.ClientRuntime,
    store: SessionPersistence = runtime.sessions,
) : dev.elanor.core.LibraryModel(runtime, store) {
    @JvmOverloads constructor(application: Application, store: SessionPersistence = SessionStore(application)) :
        this((application as ElanorApplication).runtime, store)

    class Factory(private val application: Application) : ViewModelProvider.Factory {
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            require(modelClass == LibraryModel::class.java)
            @Suppress("UNCHECKED_CAST")
            return LibraryModel(application) as T
        }
    }
}

typealias LibraryState = dev.elanor.core.LibraryState
typealias SeriesDetails = dev.elanor.core.SeriesDetails
typealias NextEpisodeState = dev.elanor.core.NextEpisodeState
