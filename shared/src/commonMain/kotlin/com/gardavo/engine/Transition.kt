package com.gardavo.engine

/** A reducer's next state and side effects. */
data class Transition<S>(
    /** State to publish before executing the effects. */
    val state: S,
    /** Operations the runtime must execute in list order. */
    val effects: List<Effect> = emptyList(),
)
