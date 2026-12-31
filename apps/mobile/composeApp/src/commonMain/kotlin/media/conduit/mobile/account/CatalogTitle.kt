package media.conduit.mobile.account

fun mediaTypeLabel(type: String): String {
    val normalized = type.trim().lowercase()
    return when (normalized) {
        "movie" -> "Film"
        "series" -> "Diziler"
        else -> normalized.replaceFirstChar { it.uppercase() }.ifBlank { "Katalog" }
    }
}

private fun mediaTypePluralLabel(type: String): String =
    if (type.trim().equals("movie", ignoreCase = true)) "Filmler" else mediaTypeLabel(type)

/** Shelf title for a catalog, e.g. "Popüler · Filmler". Accepts legacy "Popüler - Film" titles. */
fun formatCatalogTitle(title: String, type: String): String {
    val label = mediaTypeLabel(type)
    val plural = mediaTypePluralLabel(type)
    val base = title.trim().removeSuffix(" - $label").removeSuffix(" · $plural").trim()
    if (base.isBlank() || base.equals(label, ignoreCase = true) || base.equals(plural, ignoreCase = true)) return plural
    return "$base · $plural"
}
