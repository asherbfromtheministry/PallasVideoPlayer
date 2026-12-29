package com.vizvag.shieldvideo.data.radio

import androidx.annotation.DrawableRes
import androidx.compose.ui.graphics.Color
import com.vizvag.shieldvideo.R

/**
 * Runtime radio station used by the player UI. All stations come from user settings
 * ([CustomRadioStationConfig]); nothing is hard-coded in the player.
 *
 * [bbcServiceId] enables BBC Sounds RMS metadata when set.
 * [streamFallbackUrls] tries lower bitrates if the 320 kbps UK feed is geo-blocked.
 * [logoRes] is set for known BBC/LBC station ids when a bundled logo drawable exists.
 * [logoUrl] is a remote logo (e.g. Radio Browser) for user-added stations.
 */
data class RadioStation(
    val id: String,
    val name: String,
    val shortName: String,
    val tagline: String,
    val streamUrl: String,
    val bbcServiceId: String,
    val accent: Color,
    val accentDeep: Color,
    @DrawableRes val logoRes: Int? = null,
    val logoUrl: String? = null,
    /** True when the bundled logo is designed to sit on white (e.g. LBC). */
    val logoOnWhite: Boolean = false,
) {
    val streamFallbackUrls: List<String>
        get() {
            val urls = mutableListOf(streamUrl)
            if (streamUrl.contains("320000")) {
                urls += streamUrl.replace("320000", "96000")
                urls += streamUrl.replace("320000", "48000")
            }
            return urls.distinct()
        }

    val hasBundledOrRemoteLogo: Boolean
        get() = logoRes != null || !logoUrl.isNullOrBlank()
}

object RadioStations {
    fun all(configs: List<CustomRadioStationConfig>): List<RadioStation> =
        configs.map(::fromConfig)

    fun byId(id: String?, configs: List<CustomRadioStationConfig>): RadioStation? =
        all(configs).firstOrNull { it.id == id }

    fun fromConfig(config: CustomRadioStationConfig): RadioStation {
        val (accent, accentDeep) = accentForId(config.id)
        return RadioStation(
            id = config.id,
            name = config.name.ifBlank { "Radio" },
            shortName = shortLabel(config.name),
            tagline = config.tagline.ifBlank { "Internet radio" },
            streamUrl = config.streamUrl.trim(),
            bbcServiceId = config.bbcServiceId.trim(),
            accent = accent,
            accentDeep = accentDeep,
            logoRes = knownStreamLogo(config.streamUrl) ?: logoResForId(config.id),
            logoUrl = config.logoUrl.trim().takeIf { it.isNotBlank() },
            logoOnWhite = logoNeedsWhitePlate(config.id) || knownStreamLogo(config.streamUrl) == R.drawable.radio_logo_radio_helsinki,
        )
    }

    @DrawableRes
    private fun logoResForId(id: String): Int? = when (id) {
        "bbc_radio_one" -> R.drawable.radio_logo_bbc_radio_one
        "bbc_radio_one_dance" -> R.drawable.radio_logo_bbc_radio_one_dance
        "bbc_1xtra" -> R.drawable.radio_logo_bbc_1xtra
        "bbc_radio_two" -> R.drawable.radio_logo_bbc_radio_two
        "bbc_radio_three" -> R.drawable.radio_logo_bbc_radio_three
        "bbc_radio_four" -> R.drawable.radio_logo_bbc_radio_four
        "bbc_radio_four_extra" -> R.drawable.radio_logo_bbc_radio_four_extra
        "bbc_radio_five_live" -> R.drawable.radio_logo_bbc_radio_five_live
        "bbc_6music" -> R.drawable.radio_logo_bbc_6music
        "bbc_world_service" -> R.drawable.radio_logo_bbc_world_service
        "bbc_asian_network" -> R.drawable.radio_logo_bbc_asian_network
        "lbc_uk", "lbc_news" -> R.drawable.radio_logo_lbc
        else -> null
    }

    /** Station artwork for verified public streams, independent of custom station IDs. */
    @DrawableRes
    private fun knownStreamLogo(streamUrl: String): Int? = when (
        streamUrl.trim().removePrefix("https://").removePrefix("http://").trimEnd('/')
    ) {
        "icecast.live.yle.fi/radio/YleRS/icecast.audio" -> R.drawable.radio_logo_yle_radio_suomi
        "icecast.live.yle.fi/radio/YleRadio1/icecast.audio" -> R.drawable.radio_logo_yle_radio_one
        "icecast.live.yle.fi/radio/YleX/icecast.audio" -> R.drawable.radio_logo_ylex
        "icecast.live.yle.fi/radio/YleKlassinen/icecast.audio" -> R.drawable.radio_logo_yle_klassinen
        "stream.radiohelsinki.fi/stream" -> R.drawable.radio_logo_radio_helsinki
        else -> null
    }

    fun hasBundledLogo(id: String): Boolean = logoResForId(id) != null

    private fun logoNeedsWhitePlate(id: String): Boolean = when (id) {
        "lbc_uk", "lbc_news" -> true
        else -> false
    }

    private fun shortLabel(name: String): String {
        val trimmed = name.trim()
        if (trimmed.isBlank()) return "•"

        val rest = trimmed.removePrefix("BBC ").trim()

        Regex("^Radio (\\d+)(?:\\s+(\\w+))?").find(rest)?.let { match ->
            val num = match.groupValues[1]
            val suffix = match.groupValues.getOrNull(2)?.takeIf { it.isNotBlank() }?.first()?.uppercaseChar()
            return if (suffix != null) "R$num$suffix" else "R$num"
        }

        Regex("^(\\d+)\\s*(\\w+)").find(rest)?.let { match ->
            val num = match.groupValues[1]
            val letter = match.groupValues[2].first().uppercaseChar()
            return "$num$letter"
        }

        val words = rest.split(Regex("\\s+"))
        return when {
            words.size >= 2 -> "${words[0].first()}${words[1].first()}".uppercase()
            rest.length >= 2 -> rest.take(2).uppercase()
            else -> rest.uppercase()
        }
    }

    /** Brand accents — vivid station colours so dial cards read as a rainbow, not greyscale. */
    private fun accentForId(id: String): Pair<Color, Color> = when (id) {
        "bbc_radio_one" ->
            Color(0xFF00D4FF) to Color(0xFF003848) // cyan
        "bbc_1xtra" ->
            Color(0xFFFFC107) to Color(0xFF3D2E00) // gold
        "bbc_radio_one_dance" ->
            Color(0xFFFF2D95) to Color(0xFF5A0A32) // hot pink
        "bbc_radio_two" ->
            Color(0xFFFF8A1F) to Color(0xFF4A2808) // orange
        "bbc_radio_three" ->
            Color(0xFFE53935) to Color(0xFF3A0A08) // red
        "bbc_radio_four" ->
            Color(0xFF5C6BC0) to Color(0xFF1A2048) // indigo
        "bbc_radio_four_extra" ->
            Color(0xFFFFD54F) to Color(0xFF4A3A08) // yellow
        "bbc_radio_five_live" ->
            Color(0xFF26C6DA) to Color(0xFF0A2A30) // teal
        "bbc_6music" ->
            Color(0xFF39B54A) to Color(0xFF0F2A12) // green
        "bbc_world_service" ->
            Color(0xFFE53935) to Color(0xFF2A0E0C) // crimson
        "bbc_asian_network" ->
            Color(0xFFAB47BC) to Color(0xFF1E0A28) // purple
        "lbc_uk", "lbc_news" ->
            Color(0xFFE30613) to Color(0xFF3A080C) // LBC red
        else -> {
            val palette = listOf(
                Color(0xFFFF2D95) to Color(0xFF5A0A32), // pink
                Color(0xFF39FF14) to Color(0xFF0F2A0A), // lime
                Color(0xFFFFEB3B) to Color(0xFF3A3200), // yellow
                Color(0xFFFF8A1F) to Color(0xFF4A2808), // orange
                Color(0xFF40C4FF) to Color(0xFF0E2A38), // sky
                Color(0xFF7C4DFF) to Color(0xFF1A0A3A), // violet
                Color(0xFFFF5252) to Color(0xFF3A0A08), // coral
                Color(0xFF69F0AE) to Color(0xFF0A2A18), // mint
                Color(0xFFFF6E40) to Color(0xFF3A1408), // deep orange
                Color(0xFF18FFFF) to Color(0xFF003038), // aqua
            )
            val idx = id.hashCode().and(0x7FFFFFFF) % palette.size
            palette[idx]
        }
    }
}
