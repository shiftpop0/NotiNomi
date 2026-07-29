package com.notinomi.audioroutetest

import kotlinx.coroutines.sync.Mutex

/**
 * Prevents the product announcer and the retained diagnostic tests from manipulating the global
 * AudioManager communication route at the same time.
 */
object AppAudioSession {
    val mutex = Mutex()
}
