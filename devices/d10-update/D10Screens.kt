package net.appsvc.bud

internal fun lowUnplugged(level: Int, scale: Int, plugged: Int): Boolean =
    plugged == 0 && scale > 0 && level in 0..(scale / 10)

internal fun criticalBattery(level: Int, scale: Int, plugged: Int, guarded: Boolean): Boolean =
    when {
        plugged > 0 -> false
        plugged < 0 || scale <= 0 || level !in 0..scale -> guarded
        else -> level.toLong() * 100 <= scale.toLong() * (if (guarded) 7 else 5)
    }

internal fun parkRecorder(buttonOnly: Boolean, media: Boolean, command: Boolean,
                          manualStart: Boolean): Boolean =
    buttonOnly && media && !command && !manualStart
