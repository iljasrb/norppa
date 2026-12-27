package app.norppa.ui.screens

import app.norppa.data.model.Track

internal fun Track.matchesSearch(query: String): Boolean =
    query.isBlank() || "$title $artist".contains(query.trim(), ignoreCase = true)
