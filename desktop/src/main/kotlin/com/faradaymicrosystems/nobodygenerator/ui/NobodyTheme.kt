package com.faradaymicrosystems.nobodygenerator.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import com.faradaymicrosystems.nobodygenerator.runForOutput

private val Teal = Color(0xFF2BB59A)
private val Ink = Color(0xFF0B1F2A)

/** The desktop's light/dark setting; dark if it doesn't say. */
private fun desktopPrefersDark(): Boolean {
    runForOutput(
        "gdbus", "call", "--session", "--timeout", "1", "--dest", "org.freedesktop.portal.Desktop",
        "--object-path", "/org/freedesktop/portal/desktop",
        "--method", "org.freedesktop.portal.Settings.Read", "org.freedesktop.appearance", "color-scheme",
    )?.let { if ("uint32" in it) return "uint32 1" in it }
    runForOutput("gsettings", "get", "org.gnome.desktop.interface", "color-scheme")?.let { return "dark" in it }
    return true
}

@Composable
fun NobodyTheme(content: @Composable () -> Unit) {
    val dark = remember { desktopPrefersDark() }
    val scheme = if (dark) {
        darkColorScheme(
            primary = Color(0xFF7FE0C9), onPrimary = Color(0xFF00382E),
            primaryContainer = Color(0xFF005144), onPrimaryContainer = Color(0xFF9BF2DC),
            secondary = Teal, onSecondary = Color(0xFF00382E),
            secondaryContainer = Color(0xFF1C4A44), onSecondaryContainer = Color(0xFFCCE8E0),
            background = Ink, surface = Ink, surfaceVariant = Color(0xFF23404D),
            surfaceContainerLow = Color(0xFF10262F), surfaceContainer = Color(0xFF132B37),
            surfaceContainerHigh = Color(0xFF193441), surfaceContainerHighest = Color(0xFF1D3946),
        )
    } else {
        lightColorScheme(
            primary = Color(0xFF00695C), secondary = Teal,
            primaryContainer = Color(0xFFB2DFD6), onPrimaryContainer = Color(0xFF00201B),
            secondaryContainer = Color(0xFFCCE8E0), onSecondaryContainer = Color(0xFF06201B),
        )
    }
    MaterialTheme(colorScheme = scheme, content = content)
}
