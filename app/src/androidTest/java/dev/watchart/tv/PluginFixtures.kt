package dev.watchart.tv

internal val Film.watchUrl get() = installedPlugin.resolve(this, null)?.url
