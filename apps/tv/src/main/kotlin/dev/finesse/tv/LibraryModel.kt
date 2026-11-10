package dev.finesse.tv

import android.app.Application
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider

/** Android's lifecycle creates this adapter; all state and commands are implemented in commonMain. */
class LibraryModel @JvmOverloads constructor(
    application: Application,
    store: SessionPersistence = SessionStore(application),
) : dev.finesse.core.LibraryModel((application as FinesseApplication).runtime, store) {
    class Factory(private val application: Application) : ViewModelProvider.Factory {
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            require(modelClass == LibraryModel::class.java)
            @Suppress("UNCHECKED_CAST")
            return LibraryModel(application) as T
        }
    }
}

typealias LibraryState = dev.finesse.core.LibraryState
typealias SeriesDetails = dev.finesse.core.SeriesDetails
typealias NextEpisodeState = dev.finesse.core.NextEpisodeState
