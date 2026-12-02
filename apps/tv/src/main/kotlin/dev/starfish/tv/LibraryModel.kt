package dev.starfish.tv

import android.app.Application
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider

/** Android's lifecycle creates this adapter; all state and commands are implemented in commonMain. */
class LibraryModel(
    runtime: dev.starfish.core.ClientRuntime,
    store: SessionPersistence = runtime.sessions,
) : dev.starfish.core.LibraryModel(runtime, store) {
    @JvmOverloads constructor(application: Application, store: SessionPersistence = SessionStore(application)) :
        this((application as StarfishApplication).runtime, store)

    class Factory(private val application: Application) : ViewModelProvider.Factory {
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            require(modelClass == LibraryModel::class.java)
            @Suppress("UNCHECKED_CAST")
            return LibraryModel(application) as T
        }
    }
}

typealias LibraryState = dev.starfish.core.LibraryState
typealias SeriesDetails = dev.starfish.core.SeriesDetails
typealias NextEpisodeState = dev.starfish.core.NextEpisodeState
