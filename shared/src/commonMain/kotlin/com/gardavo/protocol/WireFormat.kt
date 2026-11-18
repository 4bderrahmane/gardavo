package com.gardavo.protocol

import kotlinx.serialization.json.Json

private val protocolJson =
    Json(
        builderAction = {
            classDiscriminator = "type"
            encodeDefaults = true
        },
    )

/** Encodes a session payload as JSON before encryption. */
fun encodeMessage(message: Message): String = protocolJson.encodeToString(Message.serializer(), message)

/** Reads the session payload from decrypted JSON. */
fun decodeMessage(json: String): Message = protocolJson.decodeFromString(Message.serializer(), json)

/** Encodes a key-exchange message for a peer that is still negotiating the connection. */
fun encodeHandshakeMessage(message: HandshakeMessage): String = protocolJson.encodeToString(HandshakeMessage.serializer(), message)

/** Reads the handshake step identified by the JSON type discriminator. */
fun decodeHandshakeMessage(json: String): HandshakeMessage = protocolJson.decodeFromString(HandshakeMessage.serializer(), json)

/** Encodes the counter and authenticated ciphertext for transmission. */
fun encodeSealedFrame(frame: SealedFrame): String = protocolJson.encodeToString(SealedFrame.serializer(), frame)

/** Parses the outer frame. [SessionCipher.open] authenticates and decrypts its contents. */
fun decodeSealedFrame(json: String): SealedFrame = protocolJson.decodeFromString(SealedFrame.serializer(), json)
