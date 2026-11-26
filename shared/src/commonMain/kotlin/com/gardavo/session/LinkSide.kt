package com.gardavo.session

/** Which end of the link this device is. Either role can take either side. */
enum class LinkSide {
    /** Shows the pairing code and accepts the connection. */
    LISTENER,

    /** Reads the pairing code and opens the connection. */
    CONNECTOR,
}
