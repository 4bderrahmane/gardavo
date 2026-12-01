package com.gardavo.ui

import androidx.compose.ui.platform.ClipEntry

// Compose's ClipEntry wraps each platform's own clipboard type and has no plain-text form in common code.

internal expect fun plainTextClipEntry(text: String): ClipEntry

internal expect fun ClipEntry.plainText(): String?
