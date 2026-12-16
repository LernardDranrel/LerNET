package app.lernet.ui.controls

class TemplateChoices(
    val choices: List<Pair<String, String>>,
    val selectedId: String,
    val protectedId: String? = null,
    val catalog: List<*> = choices,
) {
    internal val current = choices.firstOrNull { it.first == selectedId }?.second
    internal val removable = choices.filter { it.first != selectedId && it.first != protectedId }
    internal val many get() = choices.size > 6
}
