package app.lernet.ui.controls

class SchemeTarget<T>(
    val owner: T,
    val title: String,
    val sources: List<Pair<T, String>>,
    val expert: Boolean,
)
