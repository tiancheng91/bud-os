package net.appsvc.bud.voice

internal enum class WakeModel(val id: String, val title: String) {
    SHERPA("sherpa", "Sherpa"),
    YAYA_C("yaya-c", "芽芽 C");

    companion object {
        const val KEY = "wake.model"
        fun from(value: String?) = entries.firstOrNull { it.id == value } ?: SHERPA
    }
}
