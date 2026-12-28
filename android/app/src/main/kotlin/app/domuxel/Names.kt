package app.domuxel

import uniffi.domuxel_ffi.HomeException
import java.util.Locale

/** French names for the keys used by the Rust core. */
private val NAMES = mapOf(
    "door" to "Porte", "window" to "Fenêtre", "passage" to "Passage",
    "radiator" to "Radiateur", "fireplace" to "Cheminée", "boiler" to "Chaudière",
    "water_heater" to "Chauffe-eau", "heat_pump" to "Climatisation / PAC", "water_meter" to "Compteur d'eau",
    "electric_meter" to "Compteur électrique", "gas_meter" to "Compteur de gaz",
    "electric_panel" to "Tableau électrique", "socket" to "Prise", "switch" to "Interrupteur",
    "light" to "Luminaire", "sink" to "Évier / lavabo", "toilet" to "WC", "shower" to "Douche",
    "bathtub" to "Baignoire", "stairs" to "Escalier", "furniture" to "Meuble",
    "sofa" to "Canapé", "bed" to "Lit", "table" to "Table", "chair" to "Chaise", "wardrobe" to "Armoire",
    "fridge" to "Réfrigérateur", "oven" to "Four", "washer" to "Lave-linge", "tv" to "Télévision", "plant" to "Plante",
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

/** Icon of an element, by the core's key. */
fun icon(key: String): Int = when (key) {
    "door" -> R.drawable.ic_door
    "window" -> R.drawable.ic_window
    "passage" -> R.drawable.ic_passage
    "radiator" -> R.drawable.ic_radiator
    "fireplace" -> R.drawable.ic_fireplace
    "boiler" -> R.drawable.ic_boiler
    "water_heater" -> R.drawable.ic_water_heater
    "heat_pump" -> R.drawable.ic_heat_pump
    "water_meter" -> R.drawable.ic_water_meter
    "electric_meter" -> R.drawable.ic_electric_meter
    "gas_meter" -> R.drawable.ic_gas_meter
    "electric_panel" -> R.drawable.ic_electric_panel
    "socket" -> R.drawable.ic_socket
    "switch" -> R.drawable.ic_switch
    "light" -> R.drawable.ic_light
    "sink" -> R.drawable.ic_sink
    "toilet" -> R.drawable.ic_toilet
    "shower" -> R.drawable.ic_shower
    "bathtub" -> R.drawable.ic_bathtub
    "stairs" -> R.drawable.ic_stairs
    "sofa" -> R.drawable.ic_sofa
    "bed" -> R.drawable.ic_bed
    "table" -> R.drawable.ic_table
    "chair" -> R.drawable.ic_chair
    "wardrobe" -> R.drawable.ic_wardrobe
    "fridge" -> R.drawable.ic_fridge
    "oven" -> R.drawable.ic_oven
    "washer" -> R.drawable.ic_washer
    "tv" -> R.drawable.ic_tv
    "plant" -> R.drawable.ic_plant
    "cold_water" -> R.drawable.ic_cold_water
    "hot_water" -> R.drawable.ic_hot_water
    "waste_water" -> R.drawable.ic_waste_water
    "heating" -> R.drawable.ic_heating
    "electricity" -> R.drawable.ic_electricity
    "gas" -> R.drawable.ic_gas
    "ventilation" -> R.drawable.ic_ventilation
    "data" -> R.drawable.ic_data
    else -> R.drawable.ic_furniture
}

fun metres(v: Double): String = String.format(Locale.FRANCE, "%.2f m", v)
fun squareMetres(v: Double): String = String.format(Locale.FRANCE, "%.1f m²", v)

/** Accepts both decimal comma and point. */
fun parseNumber(text: String): Double? = text.trim().replace(',', '.').toDoubleOrNull()
