package io.github.devasenan134.cauldron.data

import kotlinx.serialization.encodeToString
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption

// Small JSON files in the app's private storage: what the app shows and still has to send without a connection.

/** Null when there's no such file, or it's from a version that wrote it differently. */
internal inline fun <reified T> File.readJson(): T? = runCatching { Api.json.decodeFromString<T>(readText()) }.getOrNull()

/** All or nothing: the app being killed halfway leaves the old file. */
internal inline fun <reified T> File.writeJson(value: T) {
    val tmp = File("$path.tmp")
    tmp.writeText(Api.json.encodeToString(value))
    Files.move(tmp.toPath(), toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
}
