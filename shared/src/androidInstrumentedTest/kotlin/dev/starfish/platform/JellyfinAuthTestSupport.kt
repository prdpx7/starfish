package dev.starfish.platform

/** Reads the access token from a Jellyfin `Authorization: MediaBrowser ... Token="..."` header. */
fun tokenOf(authorization: String?): String? =
    authorization?.let { Regex("Token=\"([^\"]*)\"").find(it)?.groupValues?.get(1) }
