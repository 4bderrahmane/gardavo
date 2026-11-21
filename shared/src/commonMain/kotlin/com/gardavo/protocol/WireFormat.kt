package com.gardavo.protocol

import kotlinx.serialization.json.Json

private val protocolJson =
    Json(
        builderAction = {
            classDiscriminator = "type"
            encodeDefaults = true
        },
    )

fun encodeMessage(message: Message): String = protocolJson.encodeToString(Message.serializer(), message)

fun decodeMessage(json: String): Message = protocolJson.decodeFromString(Message.serializer(), json)

fun encodeHandshakeMessage(message: HandshakeMessage): String = protocolJson.encodeToString(HandshakeMessage.serializer(), message)

fun decodeHandshakeMessage(json: String): HandshakeMessage = protocolJson.decodeFromString(HandshakeMessage.serializer(), json)

fun encodeSealedFrame(frame: SealedFrame): String = protocolJson.encodeToString(SealedFrame.serializer(), frame)

/** Parses the outer frame. [SessionCipher.open] authenticates and decrypts its contents. */
fun decodeSealedFrame(json: String): SealedFrame = protocolJson.decodeFromString(SealedFrame.serializer(), json)
