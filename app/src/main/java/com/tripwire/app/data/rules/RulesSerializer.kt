package com.tripwire.app.data.rules

import androidx.datastore.core.CorruptionException
import androidx.datastore.core.Serializer
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import java.io.InputStream
import java.io.OutputStream

/** Reads and writes the rules document as JSON. */
object RulesSerializer : Serializer<RulesDocument> {

    val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        explicitNulls = false
        prettyPrint = false
    }

    override val defaultValue: RulesDocument = RulesDocument()

    override suspend fun readFrom(input: InputStream): RulesDocument = try {
        json.decodeFromString(RulesDocument.serializer(), input.readBytes().decodeToString())
    } catch (e: SerializationException) {
        throw CorruptionException("Unreadable rules file", e)
    } catch (e: IllegalArgumentException) {
        throw CorruptionException("Unreadable rules file", e)
    }

    override suspend fun writeTo(t: RulesDocument, output: OutputStream) {
        output.write(json.encodeToString(RulesDocument.serializer(), t).encodeToByteArray())
    }
}
