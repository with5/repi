package io.github.with5.repi

import kotlinx.serialization.json.Json

/** Study records omit empty fields, so the desktop's time.Time can decode them. */
val studyJson = Json {
    ignoreUnknownKeys = true
    encodeDefaults = false
    explicitNulls = false
}
