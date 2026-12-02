package dev.starfish.core

import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import kotlinx.coroutines.Job

/** SwiftUI owns this lifetime; Android uses its Activity ViewModelStore instead. */
class LibraryOwner(runtime: ClientRuntime) : ViewModelStoreOwner {
    override val viewModelStore = ViewModelStore()
    val model = ViewModelProvider.create(this, viewModelFactory {
        initializer { LibraryModel(runtime) }
    })[LibraryModel::class]

    fun close() { viewModelStore.clear() }
}

class StateObservation internal constructor(private val job: Job) {
    fun cancel() { job.cancel() }
}
