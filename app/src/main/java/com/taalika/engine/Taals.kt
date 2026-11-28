package com.taalika.engine

/**
 * A taal (rhythmic cycle).
 *
 * @param matras one entry per matra (beat); each entry is the list of bols played
 *               evenly inside that matra ("-" is a rest that lets the previous stroke ring).
 * @param vibhags sizes of the vibhags (sections); they sum to matras.size.
 * @param marks one mark per vibhag: "X" = sam, "0" = khali, numbers = tali.
 */
data class Taal(
    val name: String,
    val matras: List<List<String>>,
    val vibhags: List<Int>,
    val marks: List<String>,
    val defaultBpm: Int,
) {
    val beats: Int get() = matras.size

    /** Text shown for matra [i], e.g. "TiRaKiTa" or "-Dha". */
    fun label(i: Int): String = matras[i].joinToString("")

    /** Vibhag mark for matra [i] if it starts a vibhag, otherwise null. */
    fun markAt(i: Int): String? {
        var start = 0
        for ((v, size) in vibhags.withIndex()) {
            if (i == start) return marks[v]
            start += size
        }
        return null
    }

    override fun toString() = "$name ($beats)"
}

/**
 * Builds a taal from a compact notation:
 * matras separated by spaces, vibhags by "|", and strokes inside one matra joined with ".".
 */
private fun taal(name: String, marks: String, theka: String, defaultBpm: Int): Taal {
    val vibhagTexts = theka.split("|").map { it.trim() }
    val vibhags = mutableListOf<Int>()
    val matras = mutableListOf<List<String>>()
    for (v in vibhagTexts) {
        val ms = v.split(Regex("\\s+")).filter { it.isNotEmpty() }
        vibhags += ms.size
        ms.forEach { matras += it.split(".") }
    }
    val markList = marks.split(" ")
    require(markList.size == vibhags.size) { "$name: ${markList.size} marks for ${vibhags.size} vibhags" }
    return Taal(name, matras, vibhags, markList, defaultBpm)
}

object Taals {
    val all: List<Taal> = listOf(
        taal("Teentaal", "X 2 0 3",
            "Dha Dhin Dhin Dha | Dha Dhin Dhin Dha | Dha Tin Tin Ta | Ta Dhin Dhin Dha", 120),
        taal("Ektaal", "X 0 2 0 3 4",
            "Dhin Dhin | Dha.Ge Ti.Ra.Ki.Ta | Tu Na | Kat Ta | Dha.Ge Ti.Ra.Ki.Ta | Dhi Na", 60),
        taal("Jhaptaal", "X 2 0 3",
            "Dhi Na | Dhi Dhi Na | Ti Na | Dhi Dhi Na", 110),
        taal("Rupak", "0 1 2",
            "Tin Tin Na | Dhi Na | Dhi Na", 110),
        taal("Keherwa", "X 0",
            "Dha Ge Na Ti | Na Ka Dhi Na", 160),
        taal("Dadra", "X 0",
            "Dha Dhi Na | Dha Ti Na", 160),
        taal("Jhoomra", "X 2 0 3",
            "Dhin -.Dha Ti.Ra.Ki.Ta | Dhin Dhin Dha.Ge Ti.Ra.Ki.Ta | Tin -.Ta Ti.Ra.Ki.Ta | Dhin Dhin Dha.Ge Ti.Ra.Ki.Ta", 40),
        taal("Tilwada", "X 2 0 3",
            "Dha Ti.Ra.Ki.Ta Dhin Dhin | Dha Dha Tin Tin | Ta Ti.Ra.Ki.Ta Dhin Dhin | Dha Dha Dhin Dhin", 50),
        taal("Deepchandi", "X 2 0 3",
            "Dha Dhin - | Dha Dha Tin - | Ta Tin - | Dha Dha Dhin -", 100),
        taal("Ada Chautaal", "X 2 0 3 0 4 0",
            "Dhin Ti.Ra.Ki.Ta | Dhi Na | Tu Na | Kat Ta | Ti.Ra.Ki.Ta Dhi | Na Dhi | Dhi Na", 70),
        taal("Chautaal", "X 0 2 0 3 4",
            "Dha Dha | Din Ta | Ki.Ta Dha | Din Ta | Ti.Ta Ka.Ta | Ga.Di Ga.Na", 80),
        taal("Sooltaal", "X 0 2 3 0",
            "Dha Dha | Din Ta | Ki.Ta Dha | Ti.Ta Ka.Ta | Ga.Di Ga.Na", 90),
        taal("Dhamar", "X 2 0 3",
            "Ka Dhi Ta Dhi Ta | Dha - | Ga Ti Ta | Ti Ta Ta -", 70),
        taal("Jat", "X 2 0 3",
            "Dha - Dhin - | Dha Dha Tin - | Ta - Tin - | Dha Dha Dhin -", 80),
        taal("Addha", "X 2 0 3",
            "Dha Dhin - Dha | Dha Dhin - Dha | Dha Tin - Ta | Ta Dhin - Dha", 140),
    )
}
