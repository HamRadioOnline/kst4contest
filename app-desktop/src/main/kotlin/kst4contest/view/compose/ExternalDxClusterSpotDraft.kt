package kst4contest.view.compose

import kst4contest.model.Band
import kst4contest.model.ChatMember
import kst4contest.service.dxcluster.DxClusterProtocol
import java.math.BigDecimal
import java.math.RoundingMode

/** A fixed target and frequency choices captured when the operator opens the spot editor. */
internal data class ExternalDxClusterSpotDraft(
    val callsign: String = "",
    val frequenciesMhz: List<String> = emptyList(),
    val initialFrequencyMhz: String = "",
) {
    companion object {
        fun forOwnStation(call: String?, mainQrg: String?, secondaryQrg: String?, so2rEnabled: Boolean): ExternalDxClusterSpotDraft {
            val choices = listOfNotNull(
                explicitMHz(mainQrg),
                if (so2rEnabled) explicitMHz(secondaryQrg) else null,
            ).distinct()
            return ExternalDxClusterSpotDraft(
                callsign = onAirCall(call),
                frequenciesMhz = choices,
                // Do not guess which of two different active radio frequencies to announce.
                initialFrequencyMhz = choices.singleOrNull().orEmpty(),
            )
        }

        fun forStation(member: ChatMember): ExternalDxClusterSpotDraft {
            val current = explicitMHz(member.frequency?.get())
                ?.takeIf { Band.fromFrequency(it.toDouble()) != null }
            val recent = member.knownActiveBands.entries
                .mapNotNull { (band, info) ->
                    val frequency = info.frequency
                    if (!frequency.isFinite() || !band.isPlausible(frequency)) null
                    else formatMHz(frequency) to info.timestampEpoch
                }
                .sortedWith(compareByDescending<Pair<String, Long>> { it.second }.thenBy { it.first.toDouble() })
                .map { it.first }
            val choices = (listOfNotNull(current) + recent).distinct()
            return ExternalDxClusterSpotDraft(
                callsign = onAirCall(member.callSign?.takeIf { it.isNotBlank() } ?: member.callSignRaw),
                frequenciesMhz = choices,
                initialFrequencyMhz = choices.firstOrNull().orEmpty(),
            )
        }

        private fun explicitMHz(value: String?): String? =
            DxClusterProtocol.explicitOwnQrgMhz(value).takeIf { it.isNotBlank() }

        private fun formatMHz(value: Double): String =
            BigDecimal.valueOf(value).setScale(6, RoundingMode.HALF_UP).stripTrailingZeros().toPlainString()

        /** The chat login suffix is not part of the ON-AIR call; portable suffixes are retained. */
        private fun onAirCall(call: String?): String =
            call.orEmpty().trim().replace(Regex("-[0-9]+$"), "")
    }
}
