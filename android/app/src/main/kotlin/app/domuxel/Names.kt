package app.domuxel

import uniffi.domuxel_ffi.HomeException

/** French names for the keys used by the Rust core. */
private val NAMES = mapOf(
    "door" to "Porte", "window" to "Fenêtre", "passage" to "Passage",
    "radiator" to "Radiateur", "fireplace" to "Cheminée", "boiler" to "Chaudière",
    "water_heater" to "Chauffe-eau", "heat_pump" to "Climatisation / PAC", "water_meter" to "Compteur d'eau",
    "electric_meter" to "Compteur électrique", "gas_meter" to "Compteur de gaz",
    "electric_panel" to "Tableau électrique", "socket" to "Prise", "switch" to "Interrupteur",
    "light" to "Luminaire", "sink" to "Évier / lavabo", "toilet" to "WC", "shower" to "Douche",
    "bathtub" to "Baignoire", "stairs" to "Escalier", "furniture" to "Meuble",
    "cold_water" to "Eau froide", "hot_water" to "Eau chaude", "waste_water" to "Évacuation",
    "heating" to "Chauffage", "electricity" to "Électricité", "gas" to "Gaz",
    "ventilation" to "Ventilation", "data" to "Réseau / fibre",
    "unknown" to "Non précisé", "plasterboard" to "Placo", "brick" to "Brique", "concrete" to "Béton",
    "concrete_block" to "Parpaing", "stone" to "Pierre", "timber" to "Bois", "tiled" to "Carrelé", "glass" to "Verre",
    "parquet" to "Parquet", "laminate" to "Stratifié", "tile" to "Carrelage", "carpet" to "Moquette", "vinyl" to "Vinyle",
)

fun french(key: String) = NAMES[key] ?: key

private val ADVICE = mapOf(
    "aim lower" to "Vise plus bas, sur le sol.",
    "too far" to "Trop loin : approche-toi du coin.",
    "already marked" to "Ce coin est déjà marqué.",
    "at least three corners" to "Marque au moins trois coins.",
    "meets the ceiling" to "Vise la jonction entre un mur et le plafond.",
    "same wall" to "Les deux coins doivent être sur le même mur.",
    "too small" to "Ouverture trop petite, recommence.",
    "no wall there" to "Aucun mur à cet endroit.",
    "overlaps" to "Deux ouvertures se chevauchent.",
    "crosses itself" to "Le contour se croise : marque les coins dans l'ordre.",
    "do not match" to "Ces deux coins ne correspondent pas au mur choisi. Recommence.",
    "two points or more" to "Vise au moins deux points.",
    "too close" to "Les points sont trop proches.",
    "does not fit" to "Une ouverture ne rentre plus dans le mur.",
    "expected" to "Cette valeur n'est pas possible.",
)

/** The core speaks English; its advice is translated here. */
fun explain(e: HomeException): String {
    val message = e.message.orEmpty()
    return ADVICE.entries.firstOrNull { it.key in message }?.value ?: "Refusé : $message"
}
