package app.lernet.ui.controls

import app.lernet.config.model.ProfileFacts

/** Resolve facts lazily for the two chosen cassettes, even in a large subscription. */
class ComparisonSlot(
    val id: String,
    val name: String,
    val folder: String,
    val protocol: String,
    val facts: () -> ProfileFacts
)
