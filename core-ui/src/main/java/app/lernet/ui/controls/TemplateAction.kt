package app.lernet.ui.controls

sealed interface TemplateAction {
    data class Select(val id: String) : TemplateAction
    data class Create(val name: String) : TemplateAction
    data class Rename(val id: String, val name: String) : TemplateAction
    data class Delete(val id: String) : TemplateAction
}
