package net.appsvc.bud.voice

internal enum class WakeModel(val id: String, val title: String, val threshold: Float? = null) {
    SHERPA("sherpa", "Sherpa"),
    YAYA_E45("yaya-e45", "芽芽 E45", .997f);

    val asset get() = threshold?.let { "kws/$id.bin" }

    companion object {
        const val KEY = "wake.model"
        fun from(value: String?) = when (value) {
            "yaya-c", YAYA_E45.id -> YAYA_E45
            else -> SHERPA
        }
    }
}
