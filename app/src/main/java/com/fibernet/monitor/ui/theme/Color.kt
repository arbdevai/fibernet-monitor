package com.fibernet.monitor.ui.theme

import androidx.compose.ui.graphics.Color

// Dominant Brand Colors (Requested: #CB181B)
val CrimsonPrimary = Color(0xFFCB181B)
val CrimsonPrimaryDark = Color(0xFFA31114)
val CrimsonPrimaryLight = Color(0xFFE53935)
val CrimsonContainerLight = Color(0xFFFFDAD6)
val OnCrimsonContainerLight = Color(0xFF410002)

val CrimsonPrimaryDarkMode = Color(0xFFFFB4AB)
val CrimsonContainerDark = Color(0xFF93000A)
val OnCrimsonContainerDark = Color(0xFFFFDAD6)

// Neutral Backgrounds & Surfaces
// True neutrals: crimson lives only in the brand/accent colors above,
// so it no longer leaks a reddish tint across every surface.
val LightBackground = Color(0xFFFAFAFA)
val LightSurface = Color(0xFFFFFFFF)
val LightSurfaceVariant = Color(0xFFF0F0F1)
val LightOutline = Color(0xFF71717A)
val LightOnSurface = Color(0xFF18181B)
val LightOnSurfaceVariant = Color(0xFF52525B)

val DarkBackground = Color(0xFF0F0F10)
val DarkSurface = Color(0xFF1A1A1C)
val DarkSurfaceVariant = Color(0xFF242426)
val DarkOutline = Color(0xFFA1A1AA)
val DarkOnSurface = Color(0xFFF4F4F5)
val DarkOnSurfaceVariant = Color(0xFFA1A1AA)

// Functional Status Colors
val SignalExcellent = Color(0xFF16A34A) // > -65 dBm
val SignalGood = Color(0xFF22C55E)      // -65 to -75 dBm
val SignalFair = Color(0xFFEAB308)      // -75 to -85 dBm
val SignalWeak = Color(0xFFEF4444)      // < -85 dBm
val SignalPoor = SignalWeak             // Alias for redaman/koneksi buruk


val Band24GHz = Color(0xFF2563EB)
val Band5GHz = Color(0xFF7C3AED)
val BandLan = Color(0xFF0D9488)
