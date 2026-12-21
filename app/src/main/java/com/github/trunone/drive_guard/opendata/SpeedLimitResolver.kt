package com.github.trunone.drive_guard.opendata

/** Resolves the current speed limit from nearby NDW A1 signs and temporary speed-limit measures. */
object SpeedLimitResolver {
    private const val SIGN_RADIUS_M = 120.0
    private const val TEMP_RADIUS_M = 280.0

    fun resolve(
        lat: Double,
        lon: Double,
        signs: List<SpeedLimitSign>,
        events: List<RoadEvent>
    ): LimitResolution {
        val candidates = ArrayList<Pair<Int, String>>()

        val nearestSign = signs
            .map { it to GeoUtils.distanceMeters(lat, lon, it.lat, it.lon) }
            .filter { it.second <= SIGN_RADIUS_M }
            .minByOrNull { it.second }
        if (nearestSign != null) {
            val s = nearestSign.first
            val road = s.roadName.takeIf { it.isNotBlank() }?.let { " ($it)" } ?: ""
            candidates.add(s.speedKph to "Sign ${s.speedKph}$road")
        }

        val nearestTemp = events
            .filter { it.category == RoadEventCategory.TEMP_SPEED_LIMIT && it.speedLimitKph != null }
            .map { it to GeoUtils.distanceMeters(lat, lon, it.lat, it.lon) }
            .filter { it.second <= TEMP_RADIUS_M }
            .minByOrNull { it.second }
        if (nearestTemp != null) {
            val limit = nearestTemp.first.speedLimitKph!!
            candidates.add(limit to "Temporary limit $limit")
        }

        val limit = candidates.minOfOrNull { it.first }
        return LimitResolution(limitKph = limit, sources = candidates.map { it.second }.distinct())
    }
}
