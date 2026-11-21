package com.gardavo.engine

data class Transition<S>(
    /** State to publish before executing the effects. */
    val state: S,
    /** Operations the runtime must execute in list order. */
    val effects: List<Effect> = emptyList(),
)
