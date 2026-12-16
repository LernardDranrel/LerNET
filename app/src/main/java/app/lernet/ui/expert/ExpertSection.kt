package app.lernet.ui.expert

import app.lernet.R

internal enum class ExpertSection(val label: Int, val short: Int = label) {
    OVERVIEW(R.string.expert_section_overview),
    SCHEMA(R.string.expert_section_schema, R.string.expert_section_schema_short),
    SIMULATION(R.string.expert_section_simulation, R.string.expert_section_simulation_short),
    EXITS(R.string.expert_section_exits),
    JOURNAL(R.string.expert_section_journal),
    SAFETY(R.string.expert_section_safety),
}
