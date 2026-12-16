package app.lernet.ui.expert

import app.lernet.ui.controls.ExpertLifecycleValues

/** Seconds with millisecond precision; never round an imported lifecycle value. */
internal fun expertSecondsInput(milliseconds: Long): String =
    ExpertLifecycleValues.seconds(milliseconds)

internal fun expertIdleMilliseconds(input: String): Long? =
    ExpertLifecycleValues.milliseconds(input, 86_400_000)
