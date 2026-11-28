package mx.velomini.data

import mx.velomini.R

/**
 * Tipo de actividad, como los perfiles de Garmin. Define si usa GPS y con qué deporte se sube a Strava.
 * [stravaSport] es el "sport_type" de la API de Strava.
 */
enum class RideProfile(
    val label: String,
    val title: String,
    val icon: Int,
    val indoor: Boolean,
    val stravaSport: String,
    val commute: Boolean = false,
) {
    ROAD("Ruta", "Rodada de ruta", R.drawable.ic_bike, false, "Ride"),
    MTB("Montaña", "Rodada de montaña", R.drawable.ic_mtb, false, "MountainBikeRide"),
    GRAVEL("Gravel", "Rodada de gravel", R.drawable.ic_gravel, false, "GravelRide"),
    INDOOR("Rodillo", "Rodillo", R.drawable.ic_trainer, true, "Ride"),
    CITY("Urbana", "Rodada urbana", R.drawable.ic_city, false, "Ride", commute = true),
    EBIKE("E-bike", "Rodada en e-bike", R.drawable.ic_ebike, false, "EBikeRide");

    companion object {
        fun of(name: String?) = values().firstOrNull { it.name == name }
    }
}
