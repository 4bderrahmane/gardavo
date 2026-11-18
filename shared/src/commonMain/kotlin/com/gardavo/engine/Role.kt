package com.gardavo.engine

/** The job a device takes for one guard session. */
enum class Role {
    /** Monitors its own sensors for changes after arming. */
    GUARDED,

    /** Monitors the guarded peer and sounds an alarm if contact is lost. */
    WATCHER,
}
