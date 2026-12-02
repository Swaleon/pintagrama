package com.pintagrama.core.music

/** A named set of open strings, bottom line of the tablature first. */
data class Tuning(val id: String, val name: String, val strings: List<Int>) {
    val size: Int get() = strings.size
}

object Tunings {
    val ALL: List<Tuning> = listOf(
        Tuning("guitar-standard", "Guitarra estándar (Mi La Re Sol Si Mi)", listOf(40, 45, 50, 55, 59, 64)),
        Tuning("guitar-drop-d", "Guitarra Drop D (Re La Re Sol Si Mi)", listOf(38, 45, 50, 55, 59, 64)),
        Tuning("guitar-half-down", "Guitarra medio tono abajo (Mi♭)", listOf(39, 44, 49, 54, 58, 63)),
        Tuning("guitar-whole-down", "Guitarra un tono abajo (Re)", listOf(38, 43, 48, 53, 57, 62)),
        Tuning("guitar-dadgad", "Guitarra DADGAD", listOf(38, 45, 50, 55, 57, 62)),
        Tuning("guitar-open-g", "Guitarra Open G (Re Sol Re Sol Si Re)", listOf(38, 43, 50, 55, 59, 62)),
        Tuning("guitar-open-d", "Guitarra Open D (Re La Re Fa♯ La Re)", listOf(38, 45, 50, 54, 57, 62)),
        Tuning("guitar-7", "Guitarra de 7 cuerdas (Si Mi La Re Sol Si Mi)", listOf(35, 40, 45, 50, 55, 59, 64)),
        Tuning("bass-4", "Bajo de 4 cuerdas (Mi La Re Sol)", listOf(28, 33, 38, 43)),
        Tuning("bass-5", "Bajo de 5 cuerdas (Si Mi La Re Sol)", listOf(23, 28, 33, 38, 43)),
        Tuning("bass-drop-d", "Bajo Drop D (Re La Re Sol)", listOf(26, 33, 38, 43)),
        Tuning("ukulele", "Ukelele soprano/concierto (Sol Do Mi La)", listOf(67, 60, 64, 69)),
        Tuning("ukulele-baritone", "Ukelele barítono (Re Sol Si Mi)", listOf(50, 55, 59, 64)),
        Tuning("mandolin", "Mandolina (Sol Re La Mi)", listOf(55, 62, 69, 76)),
    )

    fun byId(id: String): Tuning? = ALL.firstOrNull { it.id == id }

    /** The preset whose strings equal [strings], if any (used to show the current choice by name). */
    fun matching(strings: List<Int>): Tuning? = ALL.firstOrNull { it.strings == strings }
}
