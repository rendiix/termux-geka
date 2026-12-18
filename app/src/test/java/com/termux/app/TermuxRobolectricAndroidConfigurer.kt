package com.termux.app

import org.robolectric.config.AndroidConfigurer
import org.robolectric.internal.bytecode.InstrumentationConfiguration
import org.robolectric.internal.bytecode.Interceptors
import org.robolectric.internal.bytecode.ShadowProviders

/**
 * Keeps pure-JNI bridge classes for `libtermux_core.so` on the parent classloader so
 * Robolectric tests mixing multiple `@Config(sdk = ...)` sandboxes in one JVM never
 * hit `UnsatisfiedLinkError: already loaded in another classloader`.
 */
class TermuxRobolectricAndroidConfigurer(
    shadowProviders: ShadowProviders
) : AndroidConfigurer(shadowProviders) {
    override fun configure(
        builder: InstrumentationConfiguration.Builder,
        interceptors: Interceptors
    ) {
        super.configure(builder, interceptors)
        builder
            .doNotAcquireClass("com.termux.terminal.NativeStyling")
            .doNotAcquireClass("com.termux.terminal.NativeTerminal")
            .doNotAcquireClass("com.termux.terminal.NativeTerminal\$WakeupCallback")
    }
}
