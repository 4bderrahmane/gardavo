package com.gardavo.engine

enum class Role {
    GUARDED,

    WATCHER,
    ;

    val opposite: Role
        get() =
            when (this) {
                GUARDED -> WATCHER
                WATCHER -> GUARDED
            }
}
